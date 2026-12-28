package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsStock;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.mapper.WmsMaterialMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockHoldMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockMapper;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.model.HoldStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 库存冻结：需要来料检验的物料采购入库后冻结为待检；检验合格（或让步接收）放行，不合格保持冻结等待退货。
 * 冻结数量记在 wms_stock.frozen_qty，出库、调拨、领料只能使用未冻结的数量；采购退货优先退冻结的不合格品
 */
@Service
@RequiredArgsConstructor
public class StockHoldService {

    private final WmsStockHoldMapper holdMapper;
    private final WmsStockMapper stockMapper;
    private final WmsMaterialMapper materialMapper;
    private final ObjectProvider<StockHoldGuard> guards;

    public PageResult<WmsStockHold> page(long current, long size, String status, String keyword, String sourceNo) {
        Page<WmsStockHold> page = Page.of(current, size);
        holdMapper.selectPageList(page, status, keyword, sourceNo);
        return PageResult.of(page);
    }

    /**
     * 采购入库后冻结需要来料检验的物料（入库单确认的同一事务中调用）
     *
     * @param sourceNo 采购入库单号（来料检验单填写的单号）
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForInspection(String sourceNo, Long orderId, Long partnerId, List<HoldLine> lines) {
        Map<Long, WmsMaterial> materials = materialMapper.selectByIds(lines.stream().map(HoldLine::materialId).distinct().toList())
                .stream().collect(Collectors.toMap(WmsMaterial::getId, Function.identity()));
        for (HoldLine l : lines) {
            WmsMaterial m = materials.get(l.materialId());
            if (m == null || !m.needsIqc() || l.qty().signum() <= 0) {
                continue;
            }
            if (stockMapper.freeze(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), l.qty()) == 0) {
                throw new BizException("wms.error.failedFreezeStockPendingInspection", StockService.describe(m));
            }
            WmsStockHold h = new WmsStockHold();
            h.setStatus(HoldStatus.PENDING);
            h.setWarehouseId(l.warehouseId());
            h.setLocationId(l.locationId());
            h.setMaterialId(l.materialId());
            h.setBatchNo(l.batchNo());
            h.setHoldQty(l.qty());
            h.setQty(l.qty());
            h.setSourceNo(sourceNo);
            h.setOrderId(orderId);
            h.setPartnerId(partnerId);
            holdMapper.insert(h);
        }
    }

    /**
     * 来料检验确认：合格 / 让步接收放行，不合格保持冻结（待退货）
     *
     * @param batchNo 检验单填写了批次时只处理该批次
     * @return 处理的冻结记录数
     */
    @Transactional
    public int inspect(String sourceNo, Long materialId, String batchNo, boolean pass, String inspNo) {
        List<WmsStockHold> holds = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getSourceNo, sourceNo)
                .eq(WmsStockHold::getMaterialId, materialId)
                .eq(StringUtils.hasText(batchNo), WmsStockHold::getBatchNo, batchNo)
                .eq(WmsStockHold::getStatus, HoldStatus.PENDING));
        for (WmsStockHold h : holds) {
            if (pass) {
                release(h, inspNo, null);
            } else {
                StatusTransitions.tryChange(holdMapper, WmsStockHold::getId, h.getId(), WmsStockHold::getStatus,
                        HoldStatus.PENDING, HoldStatus.REJECTED, w -> w.set(WmsStockHold::getInspNo, inspNo));
            }
        }
        return holds.size();
    }

    /**
     * 出货检验不合格：冻结拣出的库存，等待不合格品处置。每个库存位置最多冻结可用的数量，不足的不占用其他位置
     *
     * @param sourceNo 发货通知单号
     * @param lines    各库存位置需要冻结的数量，同一位置只有一行
     * @return 实际冻结的库存位置和数量
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<HoldLine> holdRejected(String sourceNo, String inspNo, List<HoldLine> lines) {
        List<HoldLine> frozen = new ArrayList<>();
        for (HoldLine l : lines) {
            BigDecimal qty = l.qty().signum() > 0 ? freeze(l, l.qty()) : BigDecimal.ZERO;
            if (qty.signum() <= 0) {
                continue;
            }
            WmsStockHold h = new WmsStockHold();
            h.setStatus(HoldStatus.REJECTED);
            h.setWarehouseId(l.warehouseId());
            h.setLocationId(l.locationId());
            h.setMaterialId(l.materialId());
            h.setBatchNo(l.batchNo());
            h.setHoldQty(qty);
            h.setQty(qty);
            h.setSourceNo(sourceNo);
            h.setInspNo(inspNo);
            holdMapper.insert(h);
            frozen.add(new HoldLine(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), qty));
        }
        return frozen;
    }

    /** 冻结不超过 max 的可用数量，返回实际冻结的数量；期间库存被其他单据占用时按最新的数量重试 */
    private BigDecimal freeze(HoldLine l, BigDecimal max) {
        for (int n = 0; n < 5; n++) {
            BigDecimal take = max.min(available(l));
            if (take.signum() <= 0) {
                return BigDecimal.ZERO;
            }
            if (stockMapper.freeze(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), take) > 0) {
                return take;
            }
        }
        throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
    }

    private BigDecimal available(HoldLine l) {
        WmsStock s = stockMapper.selectOne(Wrappers.<WmsStock>lambdaQuery().eq(WmsStock::getWarehouseId, l.warehouseId())
                .eq(WmsStock::getLocationId, l.locationId()).eq(WmsStock::getMaterialId, l.materialId()).eq(WmsStock::getBatchNo, l.batchNo()));
        return s == null ? BigDecimal.ZERO : s.getQty().subtract(s.getFrozenQty());
    }

    /**
     * 不合格品处置（让步接收、报废、挑选合格）：放行来源单据该物料（批次）的待检、不合格冻结库存
     *
     * @param inspNo 只放行该检验单冻结的库存，为空时不限
     * @param qty 放行的数量，为空时全部放行；冻结的数量不足时按实际冻结的放行
     * @return 放行的库存位置和数量（报废时据此生成报废出库单）
     */
    @Transactional
    public List<HoldLine> releaseBySource(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String remark) {
        return releaseBySource(sourceNo, materialId, batchNo, inspNo, qty, remark, List.of());
    }

    /** 指定实物挑选时，只解冻这些实物所在的库存位置。空列表沿用按冻结顺序释放的规则 */
    @Transactional
    public List<HoldLine> releaseBySource(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String remark,
                                          List<HoldLine> positions) {
        record Position(Long warehouse, Long location, Long material, String batch) {}
        Map<Position, BigDecimal> limits = new HashMap<>();
        positions.forEach(p -> limits.merge(new Position(p.warehouseId(), p.locationId(), p.materialId(), p.batchNo()), p.qty(), BigDecimal::add));
        List<WmsStockHold> holds = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getSourceNo, sourceNo)
                .eq(WmsStockHold::getMaterialId, materialId)
                .eq(StringUtils.hasText(batchNo), WmsStockHold::getBatchNo, batchNo)
                .eq(inspNo != null, WmsStockHold::getInspNo, inspNo)
                .in(WmsStockHold::getStatus, HoldStatus.HOLDING)
                .orderByAsc(WmsStockHold::getId));
        List<HoldLine> released = new ArrayList<>();
        BigDecimal remaining = qty;
        for (WmsStockHold h : holds) {
            BigDecimal take = remaining == null ? h.getQty() : remaining.min(h.getQty());
            if (take.signum() <= 0) {
                break;
            }
            if (!limits.isEmpty()) {
                Position key = new Position(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo());
                BigDecimal limit = limits.getOrDefault(key, BigDecimal.ZERO);
                take = take.min(limit);
                if (take.signum() <= 0) {
                    continue;
                }
                limits.put(key, limit.subtract(take));
            }
            if (take.compareTo(h.getQty()) == 0) {
                release(h, null, remark);
            } else if (holdMapper.consume(h.getId(), take, HoldStatus.RELEASED) == 0
                    || stockMapper.unfreeze(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take) == 0) {
                throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
            }
            released.add(new HoldLine(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take));
            remaining = remaining == null ? null : remaining.subtract(take);
        }
        return released;
    }

    /** 手工放行（让步接收、误判复检），待检、不合格的都可以 */
    @Transactional
    public void release(Long id, String remark) {
        WmsStockHold h = holdMapper.selectById(id);
        if (h == null || !h.getStatus().isHolding()) {
            throw new BizException("wms.error.holdRecordDoesNotExistHas");
        }
        guards.forEach(g -> g.checkManualRelease(h));
        release(h, null, remark);
    }

    /**
     * 采购退货前解冻同一订单、同一库存位置的冻结库存（先不合格、后待检），再按普通出库扣减
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForReturn(Long orderId, List<HoldLine> lines) {
        for (HoldLine l : lines) {
            BigDecimal remaining = l.qty();
            List<WmsStockHold> holds = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                    .eq(WmsStockHold::getOrderId, orderId)
                    .eq(WmsStockHold::getWarehouseId, l.warehouseId())
                    .eq(WmsStockHold::getLocationId, l.locationId())
                    .eq(WmsStockHold::getMaterialId, l.materialId())
                    .eq(WmsStockHold::getBatchNo, l.batchNo())
                    .in(WmsStockHold::getStatus, HoldStatus.HOLDING)
                    .orderByDesc(WmsStockHold::getStatus) // REJECTED 在 PENDING 之前
                    .orderByAsc(WmsStockHold::getId));
            for (WmsStockHold h : holds) {
                if (remaining.signum() <= 0) {
                    break;
                }
                BigDecimal take = remaining.min(h.getQty());
                if (holdMapper.consume(h.getId(), take, HoldStatus.RETURNED) == 0
                        || stockMapper.unfreeze(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take) == 0) {
                    throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
                }
                remaining = remaining.subtract(take);
            }
        }
    }

    /** 来源单据仍待检的冻结记录（生成来料检验任务） */
    public List<WmsStockHold> pendingBySource(String sourceNo) {
        return holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getSourceNo, sourceNo).eq(WmsStockHold::getStatus, HoldStatus.PENDING)
                .orderByAsc(WmsStockHold::getId));
    }

    /** 待检数量（MRP 视为将要可用的库存） */
    public Map<Long, BigDecimal> pendingQty(Collection<Long> materialIds) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (materialIds.isEmpty()) {
            return map;
        }
        for (Map<String, Object> row : holdMapper.selectPendingQty(materialIds)) {
            map.put(((Number) row.get("materialId")).longValue(), new BigDecimal(row.get("qty").toString()));
        }
        return map;
    }

    private void release(WmsStockHold h, String inspNo, String remark) {
        if (holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate()
                .set(WmsStockHold::getStatus, HoldStatus.RELEASED)
                .set(WmsStockHold::getQty, BigDecimal.ZERO)
                .set(inspNo != null, WmsStockHold::getInspNo, inspNo)
                .set(remark != null, WmsStockHold::getRemark, remark)
                .set(WmsStockHold::getReleaseBy, SecurityUtils.getUserIdOrNull())
                .set(WmsStockHold::getReleaseTime, LocalDateTime.now())
                .eq(WmsStockHold::getId, h.getId())
                .eq(WmsStockHold::getQty, h.getQty())
                .in(WmsStockHold::getStatus, HoldStatus.HOLDING)) == 0
                || stockMapper.unfreeze(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), h.getQty()) == 0) {
            throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
        }
    }
}
