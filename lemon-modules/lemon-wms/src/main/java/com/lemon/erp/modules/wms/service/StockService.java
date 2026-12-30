package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.framework.data.Queries;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.wms.dto.SerialLog;
import com.lemon.erp.modules.wms.dto.StockFlow;
import com.lemon.erp.modules.wms.entity.WmsBatch;
import com.lemon.erp.modules.wms.entity.WmsCheck;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsSerial;
import com.lemon.erp.modules.wms.entity.WmsStock;
import com.lemon.erp.modules.wms.entity.WmsWarehouse;
import com.lemon.erp.modules.wms.mapper.WmsBatchMapper;
import com.lemon.erp.modules.wms.mapper.WmsCheckMapper;
import com.lemon.erp.modules.wms.mapper.WmsMaterialMapper;
import com.lemon.erp.modules.wms.mapper.WmsSerialLogMapper;
import com.lemon.erp.modules.wms.mapper.WmsSerialMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockFlowMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockMapper;
import com.lemon.erp.modules.wms.mapper.WmsWarehouseMapper;
import com.lemon.erp.modules.wms.model.DocStatus;
import com.lemon.erp.modules.wms.model.SerialStatus;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockChange;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 库存核心：所有库存变动的唯一入口。在单据确认的事务中执行，任一行失败整张单据回滚。
 * <ul>
 *   <li>库存：条件更新（扣减时 {@code qty - 冻结数 >= 扣减数}），并发下不会出现负库存，冻结（待检、不合格）的库存不能出库</li>
 *   <li>批次：首次入库时登记批次及生产日期、有效期</li>
 *   <li>序列号：入库登记 / 出库核销，校验是否在库、是否在该库存位置</li>
 *   <li>流水：每次变动记录库存流水与序列号轨迹，批量写入</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class StockService {

    private final ConcurrentInsert concurrentInsert;
    private final WmsStockMapper stockMapper;
    private final WmsMaterialMapper materialMapper;
    private final WmsBatchMapper batchMapper;
    private final WmsSerialMapper serialMapper;
    private final WmsStockFlowMapper flowMapper;
    private final WmsSerialLogMapper serialLogMapper;
    private final StockReservationService reservationService;
    private final WmsCheckMapper checkMapper;
    private final WmsWarehouseMapper warehouseMapper;
    private final StockCostService costService;
    private final ObjectProvider<StockHoldGuard> holdGuards;
    private final StockHoldService holdService;

    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(StockBizType bizType, Long docId, String docNo, List<StockChange> changes) {
        apply(bizType, docId, docNo, changes, null);
    }

    /**
     * 执行库存变动
     *
     * @param bizDate 流水的业务日期，为空取单据的业务日期（在途调拨的验收、退回、让步接收按操作日期）
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(StockBizType bizType, Long docId, String docNo, List<StockChange> changes, LocalDate bizDate) {
        apply(bizType, docId, docNo, changes, bizDate, null);
    }

    /** 业务来源只在扣减库存后、校验预留余额前核销自己的预留，与其他出库保持库存 → 预留的锁顺序 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(StockBizType bizType, Long docId, String docNo, List<StockChange> changes, LocalDate bizDate, Runnable consumeReservations) {
        List<StockChange> sorted = StockChange.inPostingOrder(changes);
        if (sorted.isEmpty()) {
            return;
        }
        if (bizType != StockBizType.CHECK) {
            checkNotFrozen(sorted.stream().map(StockChange::warehouseId).collect(Collectors.toSet()));
        }
        Map<Long, WmsMaterial> materials = materialMapper.selectByIds(sorted.stream().map(StockChange::materialId).distinct().toList())
                .stream().collect(Collectors.toMap(WmsMaterial::getId, Function.identity()));
        materials.values().stream().filter(WmsMaterial::isTemplateMaterial).findFirst().ifPresent(m -> {
            throw new BizException("wms.error.multiVariantStyleSelectSpecificVariant", m.getCode(), m.getName());
        });
        // 虚拟商品（服务项目）不管库存：业务单据生成库存变动前已排除，这里兜底
        materials.values().forEach(WmsMaterialService::checkStockable);
        Long userId = SecurityUtils.getUserId();
        LocalDateTime now = LocalDateTime.now();
        List<StockFlow> flows = new ArrayList<>(sorted.size());
        List<SerialLog> serialLogs = new ArrayList<>();
        // 按单据一次校验，先锁定涉及的实物，再锁定成本、库存。库位可用数量不能代替序列号校验。
        List<StockChange> outgoing = sorted.stream().filter(c -> !c.increase() && !c.serialNos().isEmpty()).toList();
        if (!outgoing.isEmpty()) {
            holdGuards.forEach(g -> g.checkSerialOutbound(outgoing));
            holdService.checkSerialOutbound(outgoing);
        }
        // 先计价（按物料 ID 顺序锁定成本记录，初始化取变动前的库存），再更新库存
        List<StockCostService.Priced> prices = costService.price(bizType, sorted, materials);

        for (int i = 0; i < sorted.size(); i++) {
            StockChange change = sorted.get(i);
            StockCostService.Priced price = prices.get(i);
            WmsMaterial material = materials.get(change.materialId());
            if (change.increase()) {
                increase(change);
            } else {
                decrease(change, material);
            }
            if (!change.serialNos().isEmpty()) {
                applySerials(change, material);
                int direction = change.increase() ? 1 : -1;
                change.serialNos().forEach(sn -> serialLogs.add(new SerialLog(change.materialId(), sn, bizType, docId, docNo,
                        direction, change.warehouseId(), change.locationId(), change.batchNo(), userId, now)));
            }
            flows.add(new StockFlow(bizType, docId, docNo, change.warehouseId(), change.locationId(), change.materialId(),
                    change.batchNo(), change.qty(), change.bizPrice(), price.unitCost(), price.amount(),
                    change.partnerId(), change.partnerName(), userId, now, bizDate, price.rounding()));
        }
        if (bizType != StockBizType.CHECK) {
            // 盘亏是实物事实，不受预留限制；其余扣减不能占用已预留的库存
            Map<Long, Set<Long>> decreased = new TreeMap<>();
            sorted.stream().filter(c -> !c.increase())
                    .forEach(c -> decreased.computeIfAbsent(c.warehouseId(), k -> new HashSet<>()).add(c.materialId()));
            if (!decreased.isEmpty()) {
                if (consumeReservations != null) {
                    consumeReservations.run();
                }
                reservationService.checkAfterDecrease(decreased);
            }
        }
        registerBatches(sorted);
        flowMapper.insertBatch(flows);
        if (!serialLogs.isEmpty()) {
            serialLogMapper.insertBatch(serialLogs);
        }
    }

    /** 冻结仓库的盘点（未完成）期间，该仓库不能出入库、调拨 */
    private void checkNotFrozen(Set<Long> warehouseIds) {
        WmsCheck check = Queries.first(checkMapper, Wrappers.<WmsCheck>lambdaQuery().in(WmsCheck::getWarehouseId, warehouseIds)
                .eq(WmsCheck::getFreeze, 1).in(WmsCheck::getStatus, DocStatus.DRAFT, DocStatus.APPROVING));
        if (check != null) {
            WmsWarehouse w = warehouseMapper.selectById(check.getWarehouseId());
            throw new BizException("wms.error.warehouseCountedNoInboundOutboundTransfer",
                    w == null ? check.getWarehouseId() : w.getName(), check.getDocNo());
        }
    }

    private void increase(StockChange c) {
        // 首次入库不对缺失键做 UPDATE，避免 MySQL 的间隙锁阻塞其他物料插入。
        // 普通读仅决定先尝试更新还是插入，数量始终通过原子累加或唯一键插入变更。
        Long tenantId = TenantContext.currentOrPlatform();
        if (stockMapper.findStockId(c, tenantId) != null && stockMapper.increase(c, tenantId) == 1) {
            return;
        }
        WmsStock stock = new WmsStock();
        stock.setWarehouseId(c.warehouseId());
        stock.setLocationId(c.locationId());
        stock.setMaterialId(c.materialId());
        stock.setBatchNo(c.batchNo());
        stock.setQty(c.qty());
        stock.setFrozenQty(BigDecimal.ZERO);
        try {
            concurrentInsert.execute(stock, stockMapper::insert);
        } catch (DuplicateKeyException e) {
            // 并发确认的另一张单据刚好插入了同一库存记录，改为累加
            if (stockMapper.increase(c, tenantId) != 1) {
                throw e;
            }
        }
    }

    private void decrease(StockChange c, WmsMaterial material) {
        BigDecimal qty = c.qty().negate();
        if (stockMapper.decrease(c.warehouseId(), c.locationId(), c.materialId(), c.batchNo(), qty) == 0) {
            WmsStock stock = stockMapper.selectOne(Wrappers.<WmsStock>lambdaQuery()
                    .eq(WmsStock::getWarehouseId, c.warehouseId())
                    .eq(WmsStock::getLocationId, c.locationId())
                    .eq(WmsStock::getMaterialId, c.materialId())
                    .eq(WmsStock::getBatchNo, c.batchNo()));
            BigDecimal available = stock == null ? BigDecimal.ZERO : stock.getQty().subtract(stock.getFrozenQty());
            String frozen = stock == null || stock.getFrozenQty().signum() == 0 ? ""
                    : Messages.get("wms.text.moreFrozenPendingFailedInspection", stock.getFrozenQty().stripTrailingZeros().toPlainString());
            throw new BizException("wms.error.insufficientStockAvailableRequired", describe(material),
                    c.batchNo().isEmpty() ? "" : Messages.get("wms.text.batch", c.batchNo()),
                    available.stripTrailingZeros().toPlainString(), qty.stripTrailingZeros().toPlainString(), frozen);
        }
    }

    /** 入库：新序列号登记、已出库的序列号重新入库；出库：必须在该库存位置在库 */
    private void applySerials(StockChange c, WmsMaterial material) {
        Map<String, WmsSerial> existing = serialMapper.selectList(Wrappers.<WmsSerial>lambdaQuery()
                        .eq(WmsSerial::getMaterialId, c.materialId())
                        .in(WmsSerial::getSerialNo, c.serialNos()))
                .stream().collect(Collectors.toMap(WmsSerial::getSerialNo, Function.identity()));

        if (c.increase()) {
            List<Long> returned = new ArrayList<>();
            List<WmsSerial> created = new ArrayList<>();
            for (String sn : c.serialNos()) {
                WmsSerial serial = existing.get(sn);
                if (serial == null) {
                    WmsSerial s = new WmsSerial();
                    s.setMaterialId(c.materialId());
                    s.setSerialNo(sn);
                    created.add(s);
                } else if (serial.getStatus() == SerialStatus.IN_STOCK) {
                    throw new BizException("wms.error.serialNoAlreadyStock", describe(material), sn);
                } else {
                    returned.add(serial.getId());
                }
            }
            if (!created.isEmpty()) {
                created.forEach(s -> {
                    s.setWarehouseId(c.warehouseId());
                    s.setLocationId(c.locationId());
                    s.setBatchNo(c.batchNo());
                    s.setStatus(SerialStatus.IN_STOCK);
                });
                serialMapper.insertBatch(created);
            }
            if (!returned.isEmpty()) {
                serialMapper.updateSlot(returned, c.warehouseId(), c.locationId(), c.batchNo(), SerialStatus.IN_STOCK);
            }
            return;
        }

        List<Long> ids = new ArrayList<>(c.serialNos().size());
        for (String sn : c.serialNos()) {
            WmsSerial serial = existing.get(sn);
            boolean inSlot = serial != null
                    && serial.getStatus() == SerialStatus.IN_STOCK
                    && Objects.equals(serial.getWarehouseId(), c.warehouseId())
                    && serial.getLocationId() == c.locationId()
                    && Objects.equals(serial.getBatchNo(), c.batchNo());
            if (!inSlot) {
                throw new BizException("wms.error.serialNoNotStockLocation", describe(material), sn);
            }
            ids.add(serial.getId());
        }
        serialMapper.updateSlot(ids, c.warehouseId(), c.locationId(), c.batchNo(), SerialStatus.OUT);
    }

    /** 入库的批次如果还没有登记，登记批次（同一批次以第一行的生产日期、有效期为准） */
    private void registerBatches(List<StockChange> changes) {
        Map<String, StockChange> incoming = new LinkedHashMap<>();
        changes.stream().filter(c -> c.increase() && !c.batchNo().isEmpty())
                .forEach(c -> incoming.putIfAbsent(batchKey(c.materialId(), c.batchNo()), c));
        if (incoming.isEmpty()) {
            return;
        }
        Set<Long> materialIds = incoming.values().stream().map(StockChange::materialId).collect(Collectors.toSet());
        Set<String> batchNos = incoming.values().stream().map(StockChange::batchNo).collect(Collectors.toSet());
        batchMapper.selectList(Wrappers.<WmsBatch>lambdaQuery()
                        .select(WmsBatch::getMaterialId, WmsBatch::getBatchNo)
                        .in(WmsBatch::getMaterialId, materialIds)
                        .in(WmsBatch::getBatchNo, batchNos))
                .forEach(b -> incoming.remove(batchKey(b.getMaterialId(), b.getBatchNo())));
        if (incoming.isEmpty()) {
            return;
        }
        batchMapper.insertBatch(incoming.values().stream().map(c -> {
            WmsBatch batch = new WmsBatch();
            batch.setMaterialId(c.materialId());
            batch.setBatchNo(c.batchNo());
            batch.setProductionDate(c.productionDate());
            batch.setExpiryDate(c.expiryDate());
            return batch;
        }).toList());
    }

    private static String batchKey(Long materialId, String batchNo) {
        return materialId + "\n" + batchNo;
    }

    static String describe(WmsMaterial material) {
        return material == null ? "" : material.getCode() + " " + material.getName();
    }
}
