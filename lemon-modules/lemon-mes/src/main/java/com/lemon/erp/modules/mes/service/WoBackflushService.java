package com.lemon.erp.modules.mes.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.modules.mes.dto.BackflushLine;
import com.lemon.erp.modules.mes.dto.WoDocItemRequest;
import com.lemon.erp.modules.mes.entity.MesWoMaterial;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.mapper.MesWoMaterialMapper;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.service.WmsStockQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 倒冲领料：物料计划属性设为倒冲的用料不需要逐单领料，完工入库时从物料的倒冲仓库自动扣减。
 * <ul>
 *   <li>本次扣料 = 累计应耗 − 已领，累计应耗 = 需求 × (累计完工 + 报工报废) / 工单数量 + 已补料；手工领过的不会重复扣，不超过需求</li>
 *   <li>库位、批次按先到期先出自动选取，冻结、过期、不良品位的库存不用；仓库不够时不能完工</li>
 *   <li>序列号物料、返工工单不倒冲（{@code MesWoMaterialMapper.selectByWo} 返回的 backflush 已排除）</li>
 * </ul>
 * 只计算扣什么，生成领料单由 {@link MesWoDocService} 完成
 */
@Service
@RequiredArgsConstructor
class WoBackflushService {

    private static final int QTY_SCALE = 4;

    private final MesWoMaterialMapper woMaterialMapper;
    private final WmsStockQueryService stockQueryService;

    /**
     * 完工到指定数量时需要扣的料
     *
     * @param finished 累计完工数量（含本次）
     */
    List<BackflushLine> lines(MesWorkOrder wo, BigDecimal finished) {
        return woMaterialMapper.selectByWo(wo.getId()).stream().filter(MesWoMaterial::isBackflushed)
                .map(m -> line(m, need(wo, finished, m))).filter(l -> l.qty().signum() > 0).toList();
    }

    /** 提前关闭只补扣已经耗用的报废品用料，不扣未生产的部分 */
    boolean needsClosePick(MesWorkOrder wo) {
        return wo.getScrapQty().signum() > 0;
    }

    List<StockChange> previewClose(MesWorkOrder wo) {
        if (!needsClosePick(wo)) {
            return List.of();
        }
        List<StockChange> changes = new ArrayList<>();
        allocate(wo, wo.getFinishedQty(), false).forEach((warehouseId, items) -> items.forEach(i ->
                changes.add(StockChange.of(warehouseId, i.locationId(), i.materialId(), i.batchNo(), i.qty().negate(), List.of()))));
        return changes;
    }

    /**
     * 完工入库时扣料的领料明细，按仓库分组。先锁定工单用料再计算，同一工单并发完工时不会重复扣
     *
     * @throws BizException 有物料的倒冲仓库库存不足，列出全部不足的物料
     */
    Map<Long, List<WoDocItemRequest>> pick(MesWorkOrder wo, BigDecimal finished) {
        return allocate(wo, finished, true);
    }

    private Map<Long, List<WoDocItemRequest>> allocate(MesWorkOrder wo, BigDecimal finished, boolean lock) {
        List<MesWoMaterial> materials = woMaterialMapper.selectByWo(wo.getId()).stream().filter(MesWoMaterial::isBackflushed).toList();
        if (materials.isEmpty()) {
            return Map.of();
        }
        Map<Long, MesWoMaterial> current = (lock ? woMaterialMapper.selectForUpdate(wo.getId()) : materials).stream()
                .collect(Collectors.toMap(MesWoMaterial::getId, Function.identity()));
        Map<Long, List<WoDocItemRequest>> byWarehouse = new LinkedHashMap<>();
        List<String> shorts = new ArrayList<>();
        for (MesWoMaterial m : materials) {
            BigDecimal need = need(wo, finished, current.get(m.getId()));
            if (need.signum() <= 0) {
                continue;
            }
            BigDecimal left = need;
            for (Map<String, Object> slot : stockQueryService.pickCandidates(m.getBackflushWarehouseId(), m.getMaterialId())) {
                BigDecimal take = new BigDecimal(slot.get("qty").toString()).min(left);
                byWarehouse.computeIfAbsent(m.getBackflushWarehouseId(), k -> new ArrayList<>()).add(new WoDocItemRequest(m.getMaterialId(),
                        ((Number) slot.get("locationId")).longValue(), (String) slot.get("batchNo"), null, null, take, null, null));
                left = left.subtract(take);
                if (left.signum() == 0) {
                    break;
                }
            }
            if (left.signum() > 0) {
                shorts.add(Messages.get("mes.text.backflushShortLine", m.getMaterialCode() + " " + m.getMaterialName(), m.getBackflushWarehouseName(),
                        plain(need), plain(need.subtract(left))));
            }
        }
        if (!shorts.isEmpty()) {
            throw new BizException("mes.error.backflushStockShort", String.join(Messages.get("mes.text.backflushSeparator"), shorts));
        }
        return byWarehouse;
    }

    /** 累计应耗 − 已领，不小于 0；报工报废的产品同样耗用了物料 */
    private static BigDecimal need(MesWorkOrder wo, BigDecimal finished, MesWoMaterial current) {
        BigDecimal units = finished.add(Decimals.nz(wo.getScrapQty())).min(wo.getQty());
        BigDecimal used = current.getRequiredQty().multiply(units).divide(wo.getQty(), QTY_SCALE, RoundingMode.HALF_UP);
        return used.add(Decimals.nz(current.getSupplementQty())).subtract(current.getIssuedQty()).max(BigDecimal.ZERO);
    }

    private BackflushLine line(MesWoMaterial m, BigDecimal qty) {
        BigDecimal available = qty.signum() <= 0 ? BigDecimal.ZERO : Decimals.sum(
                stockQueryService.pickCandidates(m.getBackflushWarehouseId(), m.getMaterialId()), s -> new BigDecimal(s.get("qty").toString()));
        return new BackflushLine(m.getMaterialId(), m.getMaterialCode(), m.getMaterialName(), m.getUnit(), m.getBackflushWarehouseId(),
                m.getBackflushWarehouseName(), qty, available);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
