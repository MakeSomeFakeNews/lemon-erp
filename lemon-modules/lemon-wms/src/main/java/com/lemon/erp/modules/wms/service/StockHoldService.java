package com.lemon.erp.modules.wms.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsSerial;
import com.lemon.erp.modules.wms.entity.WmsStock;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.mapper.WmsMaterialMapper;
import com.lemon.erp.modules.wms.mapper.WmsSerialMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockHoldMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockMapper;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.model.HoldStatus;
import com.lemon.erp.modules.wms.model.IncomingHoldChanged;
import com.lemon.erp.modules.wms.model.SerialStatus;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.dto.HeldSerial;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.wms.model.WmsConstants.joinSerials;
import static com.lemon.erp.modules.wms.model.WmsConstants.splitSerials;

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
    private final WmsSerialMapper serialMapper;
    private final ObjectProvider<StockHoldGuard> guards;
    private final ApplicationEventPublisher eventPublisher;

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
            h.setSerialNos(joinSerials(l.serialNos()));
            holdMapper.insert(h);
        }
    }

    /** 入库单及其冻结行在同一事务建立。按不变来源解析主键，再与退货共用主键锁，先冻结明细、后检验单 */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<WmsStockHold> lockReceipts(Collection<String> sources) {
        if (sources.isEmpty()) {
            return List.of();
        }
        return lockRows(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery().select(WmsStockHold::getId)
                .isNotNull(WmsStockHold::getOrderId).in(WmsStockHold::getSourceNo, sources)));
    }

    private List<WmsStockHold> lockRows(List<WmsStockHold> rows) {
        return rows.isEmpty() ? List.of() : holdMapper.lockByIds(rows.stream().map(WmsStockHold::getId).sorted().toList());
    }

    private record IncomingLot(String batchNo, List<WmsStockHold> pending) {
    }

    /** 以入库单、物料、批次为检验单位。冻结行跨库位合计，退货或先前放行的部分不能再次计入 */
    private IncomingLot incomingLot(String sourceNo, Long materialId, String batchNo, BigDecimal inspectQty) {
        List<WmsStockHold> receipt = lockReceipts(List.of(sourceNo)).stream()
                .filter(h -> materialId.equals(h.getMaterialId())).toList();
        if (receipt.isEmpty()) {
            // 该次入库未要求来料冻结，可登记检验，但不会改变库存。
            return new IncomingLot(batchNo, List.of());
        }
        List<String> batches = receipt.stream().map(WmsStockHold::getBatchNo).distinct().toList();
        if (!StringUtils.hasText(batchNo) && batches.size() != 1) {
            throw new BizException("wms.error.iqcBatchRequired");
        }
        String batch = StringUtils.hasText(batchNo) ? batchNo.trim() : batches.get(0);
        List<WmsStockHold> pending = receipt.stream().filter(h -> batch.equals(h.getBatchNo()) && h.getStatus() == HoldStatus.PENDING).toList();
        BigDecimal remaining = Decimals.sum(pending, WmsStockHold::getQty);
        if (remaining.signum() <= 0 || remaining.compareTo(inspectQty) != 0) {
            throw new BizException("wms.error.iqcPendingQty", remaining.stripTrailingZeros().toPlainString());
        }
        return new IncomingLot(batch.isEmpty() ? null : batch, pending);
    }

    /** 录入时锁定并校验送检批量；只有一个批次时自动带入该批次 */
    @Transactional(propagation = Propagation.MANDATORY)
    public String checkIncomingLot(String sourceNo, Long materialId, String batchNo, BigDecimal inspectQty) {
        return incomingLot(sourceNo, materialId, batchNo, inspectQty).batchNo();
    }

    /** 确认时再次按实际剩余待检批量校验。只放行或判退本次锁定的同批次待检行 */
    @Transactional(propagation = Propagation.MANDATORY)
    public int inspect(String sourceNo, Long materialId, String batchNo, BigDecimal inspectQty, boolean pass, String inspNo) {
        List<WmsStockHold> holds = incomingLot(sourceNo, materialId, batchNo, inspectQty).pending();
        for (WmsStockHold h : holds) {
            if (pass) {
                release(h, inspNo, null);
            } else if (!StatusTransitions.tryChange(holdMapper, WmsStockHold::getId, h.getId(), WmsStockHold::getStatus,
                    HoldStatus.PENDING, HoldStatus.REJECTED, w -> w.set(WmsStockHold::getInspNo, inspNo))) {
                throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
            }
        }
        return holds.size();
    }

    /**
     * 出货检验不合格：冻结拣出的库存，等待不合格品处置。每个库存位置最多冻结可用的数量，不足的不占用其他位置
     *
     * @param sourceNo 发货通知单号
     * @param lines    各库存位置需要冻结的数量，同一位置只有一行；能确定实物的带上序列号，已由来料冻结的不重复占用冻结数
     * @return 实际冻结的库存位置和数量
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<HoldLine> holdRejected(String sourceNo, String inspNo, List<HoldLine> lines) {
        List<HoldLine> frozen = new ArrayList<>();
        for (HoldLine l : lines) {
            List<String> covered = covered(l);
            // 逐件一行，来料与出货的责任分别解除
            covered.forEach(sn -> insertRejected(l, BigDecimal.ONE, sourceNo, inspNo, sn));
            BigDecimal extra = l.qty().subtract(BigDecimal.valueOf(covered.size()));
            BigDecimal added = extra.signum() > 0 ? freeze(l, extra) : BigDecimal.ZERO;
            if (added.signum() > 0) {
                insertRejected(l, added, sourceNo, inspNo, null);
            }
            BigDecimal qty = added.add(BigDecimal.valueOf(covered.size()));
            if (qty.signum() <= 0) {
                continue;
            }
            frozen.add(new HoldLine(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), qty));
        }
        return frozen;
    }

    /**
     * 可以由来料冻结抵扣的实物。来料部分挑选、让步后分不清是哪几件，剩下的冻结数可能少于登记的序列号，
     * 抵扣数不超过来料在该库存位置实际冻结、还没有被其他判退抵扣的数量，其余由本次另行冻结
     */
    private List<String> covered(HoldLine l) {
        if (l.serialNos().isEmpty()) {
            return List.of();
        }
        List<Incoming> holds = incoming(l.materialId(), true).stream().filter(x -> samePosition(x.hold(), l)).toList();
        if (holds.isEmpty()) {
            return List.of();
        }
        List<String> used = new ArrayList<>(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                        .eq(WmsStockHold::getCovered, 1).in(WmsStockHold::getStatus, HoldStatus.HOLDING)
                        .eq(WmsStockHold::getMaterialId, l.materialId()).orderByAsc(WmsStockHold::getId)).stream()
                .filter(h -> samePosition(h, l)).map(WmsStockHold::getSerialNos).toList());
        List<String> result = new ArrayList<>();
        for (Incoming x : holds) {
            long room = x.hold().getQty().longValue();
            for (String sn : List.copyOf(used)) {
                if (room > 0 && x.serials().contains(sn)) {
                    used.remove(sn);
                    room--;
                }
            }
            for (String sn : l.serialNos()) {
                if (room > 0 && x.serials().contains(sn) && !result.contains(sn)) {
                    result.add(sn);
                    room--;
                }
            }
        }
        return result;
    }

    private static boolean samePosition(WmsStockHold h, HoldLine l) {
        return h.getWarehouseId().equals(l.warehouseId()) && h.getLocationId() == l.locationId()
                && h.getMaterialId().equals(l.materialId()) && h.getBatchNo().equals(l.batchNo());
    }

    /** @param covered 已由来料冻结的序列号，为空时本行占用冻结数 */
    private void insertRejected(HoldLine l, BigDecimal qty, String sourceNo, String inspNo, String covered) {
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
        h.setSerialNos(covered);
        h.setCovered(covered == null ? 0 : 1);
        holdMapper.insert(h);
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
        return releaseBySource(sourceNo, materialId, batchNo, inspNo, qty, remark, List.of(), false);
    }

    /** 退货先占用较早的冻结行。挑选合格从末行放行，避免跨库位释放仍待退货的实物。 */
    @Transactional
    public List<HoldLine> releaseSorted(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String remark) {
        return releaseBySource(sourceNo, materialId, batchNo, inspNo, qty, remark, List.of(), true);
    }

    /** 指定实物挑选时，只解冻这些实物所在的库存位置。空列表沿用按冻结顺序释放的规则 */
    @Transactional
    public List<HoldLine> releaseBySource(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String remark,
                                          List<HoldLine> positions) {
        return releaseBySource(sourceNo, materialId, batchNo, inspNo, qty, remark, positions, false);
    }

    private List<HoldLine> releaseBySource(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String remark,
                                           List<HoldLine> positions, boolean newestFirst) {
        record Position(Long warehouse, Long location, Long material, String batch) {}
        Map<Position, BigDecimal> limits = new HashMap<>();
        positions.forEach(p -> limits.merge(new Position(p.warehouseId(), p.locationId(), p.materialId(), p.batchNo()), p.qty(), BigDecimal::add));
        List<WmsStockHold> holds = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getSourceNo, sourceNo)
                .eq(WmsStockHold::getMaterialId, materialId)
                .eq(StringUtils.hasText(batchNo), WmsStockHold::getBatchNo, batchNo)
                .eq(inspNo != null, WmsStockHold::getInspNo, inspNo)
                .in(WmsStockHold::getStatus, HoldStatus.PENDING, HoldStatus.REJECTED)
                .orderBy(true, !newestFirst, WmsStockHold::getId));
        // 指定了实物时，逐件冻结的行先按序列号匹配，不能放行同一位置的其他件
        Set<String> selected = positions.stream().flatMap(p -> p.serialNos().stream()).collect(Collectors.toSet());
        if (!selected.isEmpty()) {
            holds = holds.stream().filter(h -> !identified(h) || selected.contains(h.getSerialNos()))
                    .sorted(Comparator.comparing(h -> !identified(h))).toList();
        }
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
            } else {
                List<Long> dependents = coveredBy(h, null);
                if (holdMapper.consume(h.getId(), take, HoldStatus.RELEASED) == 0) {
                    throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
                }
                unfreeze(h, take, dependents);
            }
            released.add(new HoldLine(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take));
            remaining = remaining == null ? null : remaining.subtract(take);
        }
        return released;
    }

    /**
     * 来料判定报废：转为待报废，实物继续冻结，直到报废出库（{@link #releaseForScrap}）、退货，或在冻结记录中手工放行撤销报废。
     * 评审之前已被手工放行的重新冻结，仍在库的不足报废数量时不能报废
     *
     * @param scrapNo 不合格品处理单号，作为待报废冻结的来源
     * @param previousReleases 之前已执行处置的放行备注
     * @param previousReturns 挑选前已判退的数量，扣除实际退回的部分后优先留在原冻结行
     * @return 待报废的库存位置和数量。部分报废分不清是哪几件时，序列号为全部候选
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<HoldLine> scrapBySource(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, String scrapNo,
                                        Set<String> previousReleases, BigDecimal previousReturns) {
        Map<Long, Set<String>> serials = new HashMap<>();
        incoming(materialId, true).forEach(x -> serials.put(x.hold().getId(), x.serials()));
        ReviewStock stock = reviewStock(sourceNo, materialId, batchNo, inspNo, previousReleases, previousReturns);
        BigDecimal available = stock.available();
        List<HoldLine> lines = new ArrayList<>();
        BigDecimal remaining = qty;
        for (WmsStockHold h : stock.holds()) {
            BigDecimal take = remaining.min(h.getQty()).min(available);
            if (take.signum() <= 0) {
                break;
            }
            if (holdMapper.consume(h.getId(), take, HoldStatus.RELEASED) == 0) {
                throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
            }
            holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getRemark, scrapRemark(scrapNo))
                    .eq(WmsStockHold::getId, h.getId()));
            List<String> own = List.copyOf(serials.getOrDefault(h.getId(), Set.of()));
            HoldLine line = new HoldLine(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take, own);
            insertHold(h, line, HoldStatus.SCRAPPING, scrapNo);
            lines.add(line);
            remaining = remaining.subtract(take);
            available = available.subtract(take);
        }
        BigDecimal missing = remaining.signum() <= 0 ? BigDecimal.ZERO
                : refreeze(stock, materialId, remaining, HoldStatus.SCRAPPING, scrapNo, lines, false);
        if (missing.signum() > 0) {
            throw new BizException("wms.error.scrapStockNotEnough", sourceNo, qty.subtract(missing).stripTrailingZeros().toPlainString(),
                    qty.stripTrailingZeros().toPlainString());
        }
        return lines;
    }

    /**
     * 来料判定退货、挑选：评审之前已被手工放行的重新冻结为不合格，等待采购退货或挑选结果。来料可能在评审之前就已退给供应商，不足的不报错
     *
     * @param qty      本次判定退货（挑选）的数量
     * @param required 应保持冻结的数量：本处理单全部判定退货的（含以前评审的），加上仍待挑选的
     * @param previousReleases 之前已执行处置的放行备注
     * @param previousReturns 本轮开始前已经判定退货的数量，其中已手工放行的部分仍留在原行
     * @param sorting  本轮最后执行的挑选，退货和挑选份额已全部分配
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReturnHold holdAgain(String sourceNo, Long materialId, String batchNo, String inspNo, BigDecimal qty, BigDecimal required,
                                Set<String> previousReleases, BigDecimal previousReturns, boolean sorting) {
        ReviewStock stock = reviewStock(sourceNo, materialId, batchNo, inspNo, previousReleases, previousReturns);
        // 之前判退后又手工放行的份额不参与本轮分配。重新冻结会改变原行顺序，挤占其他库位的挑选品。
        BigDecimal reserved = Decimals.sum(stock.released(), ReleasedHold::reserved);
        BigDecimal outstanding = required.subtract(stock.returned()).subtract(reserved).max(BigDecimal.ZERO);
        BigDecimal held = Decimals.sum(stock.holds(), WmsStockHold::getQty);
        BigDecimal need = qty.min(outstanding.subtract(held)).max(BigDecimal.ZERO);
        List<HoldLine> lines = new ArrayList<>();
        BigDecimal missing = refreeze(stock, materialId, need, HoldStatus.REJECTED, null, lines, sorting && StringUtils.hasText(inspNo));
        return new ReturnHold(lines, missing, held.add(Decimals.sum(lines, HoldLine::qty)), outstanding);
    }

    /** 同一手工放行行可以同时包含已判退的份额和本轮可重新冻结的份额。 */
    private record ReleasedHold(WmsStockHold hold, BigDecimal reserved) {
    }

    /** 复审仅可处置未分给之前退货的库存。放行不会改变原冻结行的先后次序。 */
    private record ReviewStock(boolean recorded, List<WmsStockHold> holds, BigDecimal available, BigDecimal returned,
                               List<ReleasedHold> released) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public BigDecimal reviewAvailable(String sourceNo, Long materialId, String batchNo, String inspNo, Set<String> previousReleases,
                                      BigDecimal previousReturns) {
        return reviewStock(sourceNo, materialId, batchNo, inspNo, previousReleases, previousReturns).available();
    }

    private ReviewStock reviewStock(String sourceNo, Long materialId, String batchNo, String inspNo, Set<String> previousReleases,
                                    BigDecimal previousReturns) {
        List<WmsStockHold> rows = lockRows(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery().select(WmsStockHold::getId)
                .eq(WmsStockHold::getSourceNo, sourceNo).eq(WmsStockHold::getMaterialId, materialId)
                .eq(StringUtils.hasText(batchNo), WmsStockHold::getBatchNo, batchNo)
                .eq(inspNo != null, WmsStockHold::getInspNo, inspNo)));
        BigDecimal returned = Decimals.sum(rows.stream().filter(h -> h.getStatus() == HoldStatus.RETURNED).toList(), WmsStockHold::getHoldQty);
        BigDecimal left = previousReturns.subtract(returned).max(BigDecimal.ZERO);
        BigDecimal available = BigDecimal.ZERO;
        List<ReleasedHold> released = new ArrayList<>();
        List<WmsStockHold> holds = new ArrayList<>();
        // 锁定读按 ID 升序。仍冻结和手工放行的行一起预留，避免误把另一库位的挑选品算作待退货。
        for (WmsStockHold h : rows) {
            if (h.getStatus() == HoldStatus.PENDING || h.getStatus() == HoldStatus.REJECTED) {
                holds.add(h);
                BigDecimal keep = left.min(h.getQty());
                left = left.subtract(keep);
                available = available.add(h.getQty().subtract(keep));
            } else if (canRefreeze(h, previousReleases)) {
                BigDecimal keep = left.min(refreezable(h));
                left = left.subtract(keep);
                released.add(new ReleasedHold(h, keep));
            }
        }
        if (previousReturns.signum() > 0) {
            java.util.Collections.reverse(holds);
        }
        return new ReviewStock(!rows.isEmpty(), holds, available, returned, released);
    }

    private static boolean canRefreeze(WmsStockHold h, Set<String> dispositionRemarks) {
        if (h.getStatus() != HoldStatus.RELEASED || h.getReleaseTime() == null || refreezable(h).signum() <= 0) {
            return false;
        }
        // 手工备注可能恰好与处置备注相同。只有未记录放行数量的历史行才按备注排除已处置的库存。
        return h.getReleaseQty() != null || h.getRemark() == null || !dispositionRemarks.contains(h.getRemark());
    }

    /**
     * 重新冻结的结果
     *
     * @param lines   重新冻结的库存位置、数量和候选序列号
     * @param missing 没有冻结的数量（已退货、移动或使用）
     * @param held    该检验单现在合计冻结的不合格数量
     * @param outstanding 扣除已实际退货、之前判退后手工放行的份额后仍应冻结的退货、挑选数量
     */
    public record ReturnHold(List<HoldLine> lines, BigDecimal missing, BigDecimal held, BigDecimal outstanding) {
    }

    private static String scrapRemark(String scrapNo) {
        return "报废 " + scrapNo; // i18n-ignore 存入冻结记录备注
    }

    private WmsStockHold insertHold(WmsStockHold origin, HoldLine line, HoldStatus status, String sourceNo) {
        WmsStockHold s = new WmsStockHold();
        s.setStatus(status);
        s.setWarehouseId(line.warehouseId());
        s.setLocationId(line.locationId());
        s.setMaterialId(line.materialId());
        s.setBatchNo(line.batchNo());
        s.setHoldQty(line.qty());
        s.setQty(status == HoldStatus.RETURNED ? BigDecimal.ZERO : line.qty());
        s.setSourceNo(sourceNo);
        s.setInspNo(origin.getInspNo());
        s.setOrderId(origin.getOrderId());
        s.setPartnerId(origin.getPartnerId());
        s.setSerialNos(joinSerials(line.serialNos()));
        holdMapper.insert(s);
        return s;
    }

    /**
     * 判定报废、退货的数量超过仍冻结的：评审之前已被手工放行，按原冻结记录重新冻结。序列号物料按实物现在的位置，其他物料按原库存位置。
     * 从来没有冻结过的（不要求来料检验的物料）不处理
     *
     * @param status 待报废（来源为处理单号）或不合格（来源仍为入库单号）
     * @param lines  加入重新冻结的位置
     * @param finishSorting 挑选最后执行，结清本轮未用完的放行额度，只保留之前判退的份额
     * @return 不足的数量
     */
    private BigDecimal refreeze(ReviewStock stock, Long materialId, BigDecimal qty, HoldStatus status, String ncrNo,
                                List<HoldLine> lines, boolean finishSorting) {
        if (!stock.recorded()) {
            return BigDecimal.ZERO;
        }
        // 拆分处置时同一检验单的多行可以共享候选序列号，已占用的数量不能重复冻结。
        List<Incoming> held = new ArrayList<>();
        if (qty.signum() > 0 && !stock.released().isEmpty()) {
            held.addAll(incoming(materialId, true));
        }
        BigDecimal remaining = qty;
        for (ReleasedHold released : stock.released()) {
            WmsStockHold h = released.hold();
            BigDecimal limit = remaining.min(refreezable(h).subtract(released.reserved()));
            BigDecimal before = remaining;
            for (HoldLine at : positions(h, limit, held)) {
                BigDecimal take = freeze(at, at.qty().min(limit));
                if (take.signum() <= 0) {
                    continue;
                }
                HoldLine line = new HoldLine(at.warehouseId(), at.locationId(), at.materialId(), at.batchNo(), take, at.serialNos());
                WmsStockHold added = insertHold(h, line, status, status == HoldStatus.SCRAPPING ? ncrNo : h.getSourceNo());
                lines.add(line);
                held.add(new Incoming(added, Set.copyOf(line.serialNos())));
                limit = limit.subtract(take);
                remaining = remaining.subtract(take);
            }
            BigDecimal taken = before.subtract(remaining);
            BigDecimal left = finishSorting ? released.reserved() : refreezable(h).subtract(taken);
            // 手工放行后可能又办理采购退货，不能覆盖已核减的可重冻数量。
            if (left.compareTo(refreezable(h)) < 0 && holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate()
                    .set(WmsStockHold::getReleaseQty, left)
                    .eq(WmsStockHold::getId, h.getId()).eq(WmsStockHold::getStatus, HoldStatus.RELEASED)
                    .isNull(h.getReleaseQty() == null, WmsStockHold::getReleaseQty)
                    .eq(h.getReleaseQty() != null, WmsStockHold::getReleaseQty, h.getReleaseQty())) != 1) {
                throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
            }
        }
        return remaining;
    }

    /** 已放行的实物现在的库存位置和最多可冻结的数量 */
    private List<HoldLine> positions(WmsStockHold h, BigDecimal qty, List<Incoming> held) {
        if (qty.signum() <= 0) {
            return List.of();
        }
        List<String> recorded = splitSerials(h.getSerialNos());
        if (recorded.isEmpty()) {
            WmsMaterial m = materialMapper.selectById(h.getMaterialId());
            // 旧记录没有保存序列号的，不能确定是哪几件
            return m != null && m.isSerialManaged() ? List.of()
                    : List.of(new HoldLine(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), qty));
        }
        // 其他检验单的实物、序列号已完全确定的冻结行，不能再供本次选择。
        Set<String> excluded = new HashSet<>();
        List<Incoming> shared = new ArrayList<>();
        for (Incoming x : held) {
            if (h.getInspNo() != null && h.getInspNo().equals(x.hold().getInspNo())
                    && BigDecimal.valueOf(x.serials().size()).compareTo(x.hold().getQty()) > 0) {
                shared.add(x);
            } else {
                excluded.addAll(x.serials());
            }
        }
        List<String> serials = recorded.stream().filter(sn -> !excluded.contains(sn)).toList();
        if (serials.isEmpty()) {
            return List.of();
        }
        record Position(Long warehouseId, Long locationId, String batchNo) {}
        Map<Position, List<String>> found = new LinkedHashMap<>();
        serialMapper.selectList(Wrappers.<WmsSerial>lambdaQuery().eq(WmsSerial::getMaterialId, h.getMaterialId())
                        .in(WmsSerial::getSerialNo, serials).eq(WmsSerial::getStatus, SerialStatus.IN_STOCK).orderByAsc(WmsSerial::getId))
                .forEach(s -> found.computeIfAbsent(new Position(s.getWarehouseId(), s.getLocationId(), s.getBatchNo()), k -> new ArrayList<>())
                        .add(s.getSerialNo()));
        List<HoldLine> list = new ArrayList<>();
        found.forEach((p, own) -> {
            BigDecimal room = BigDecimal.valueOf(own.size());
            for (Incoming x : shared) {
                long overlap = own.stream().filter(x.serials()::contains).count();
                room = room.subtract(x.hold().getQty().min(BigDecimal.valueOf(overlap)));
            }
            if (room.signum() > 0) {
                list.add(new HoldLine(p.warehouseId(), p.locationId(), h.getMaterialId(), p.batchNo(), room, own));
            }
        });
        return list;
    }

    /**
     * 报废出库扣减库存之前，解冻同一库存位置（序列号物料为同一实物）的待报废库存，并记下报废出库单，供冲销时恢复。
     *
     * @param sourceNo 由处理单生成的报废出库单只解除该处理单的冻结，手工新增的为空
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForScrap(Long docId, String docNo, String sourceNo, List<HoldLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        BigDecimal missing = Decimals.sum(releaseLines(lockMaterials(lines, null), h -> h.getStatus() == HoldStatus.SCRAPPING
                        && (sourceNo == null || sourceNo.equals(h.getSourceNo())), lines, HoldStatus.RELEASED,
                (h, taken) -> recordScrap(h, taken, docId, docNo)), HoldLine::qty);
        // 处理单的来料已退供应商、手工放行或用其他单据报废的，原草稿不能再扣同库位的其他库存。
        // 出货检验、旧版处置的报废在生成草稿时已经解冻，没有待报废记录，不检查
        if (sourceNo != null && missing.signum() > 0 && holdMapper.selectCount(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getSourceNo, sourceNo)) > 0) {
            throw new BizException("wms.error.scrapHoldMissing", docNo, sourceNo, missing.stripTrailingZeros().toPlainString());
        }
    }

    /** 记录报废出库单解除的冻结。只用了一部分时拆成两行，剩余的继续待报废 */
    private void recordScrap(WmsStockHold h, HoldLine taken, Long docId, String docNo) {
        String remark = "报废出库 " + docNo; // i18n-ignore 存入冻结记录备注
        String serials = joinSerials(taken.serialNos());
        if (taken.qty().compareTo(h.getQty()) == 0) {
            holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getScrapDocId, docId)
                    .set(WmsStockHold::getHoldQty, taken.qty()).set(WmsStockHold::getSerialNos, serials).set(WmsStockHold::getRemark, remark)
                    .eq(WmsStockHold::getId, h.getId()));
            return;
        }
        holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getHoldQty, h.getHoldQty().subtract(taken.qty()))
                .eq(WmsStockHold::getId, h.getId()));
        h.setHoldQty(h.getHoldQty().subtract(taken.qty()));
        WmsStockHold used = new WmsStockHold();
        used.setStatus(HoldStatus.RELEASED);
        used.setWarehouseId(h.getWarehouseId());
        used.setLocationId(h.getLocationId());
        used.setMaterialId(h.getMaterialId());
        used.setBatchNo(h.getBatchNo());
        used.setHoldQty(taken.qty());
        used.setQty(BigDecimal.ZERO);
        used.setSourceNo(h.getSourceNo());
        used.setInspNo(h.getInspNo());
        used.setOrderId(h.getOrderId());
        used.setPartnerId(h.getPartnerId());
        used.setSerialNos(serials);
        used.setScrapDocId(docId);
        used.setRemark(remark);
        holdMapper.insert(used);
    }

    /** 冲销报废出库、库存加回之后，恢复该单解除的待报废冻结。报废的决定没有撤销，退回的实物仍不能使用 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreScrap(Long docId, String redNo) {
        for (WmsStockHold h : lockRows(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery().select(WmsStockHold::getId)
                .eq(WmsStockHold::getScrapDocId, docId)))) {
            if (stockMapper.freeze(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), h.getHoldQty()) == 0) {
                throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
            }
            holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getStatus, HoldStatus.SCRAPPING)
                    .set(WmsStockHold::getQty, h.getHoldQty()).set(WmsStockHold::getScrapDocId, null)
                    .set(WmsStockHold::getRemark, "冲销报废出库 " + redNo) // i18n-ignore 存入冻结记录备注
                    .eq(WmsStockHold::getId, h.getId()));
        }
    }

    /** 手工放行（让步接收、误判复检、撤销报废），待检、不合格、待报废的都可以 */
    @Transactional
    public void release(Long id, String remark) {
        WmsStockHold h = holdMapper.selectById(id);
        if (h == null || !h.getStatus().isHolding()) {
            throw new BizException("wms.error.holdRecordDoesNotExistHas");
        }
        if (h.getOrderId() != null) {
            List<WmsStockHold> receipt = lockReceipts(List.of(h.getSourceNo()));
            WmsStockHold current = receipt.stream()
                    .filter(row -> row.getId().equals(id) && row.getStatus().isHolding()).findFirst()
                    .orElseThrow(() -> new BizException("wms.error.holdRecordDoesNotExistHas"));
            guards.forEach(g -> g.checkManualRelease(current));
            release(current, null, remark, current.getStatus() == HoldStatus.REJECTED ? current.getQty() : BigDecimal.ZERO);
            if (current.getStatus() == HoldStatus.PENDING) {
                current.setQty(BigDecimal.ZERO);
                pendingChanged(current, receipt);
            }
        } else {
            guards.forEach(g -> g.checkManualRelease(h));
            release(h, null, remark, h.getQty());
        }
    }

    /**
     * 采购退货前解冻同一订单、同一库存位置的冻结库存（先不合格、待报废，后待检），再按普通出库扣减
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseForReturn(Long orderId, List<HoldLine> lines) {
        if (lines.isEmpty()) {
            return;
        }
        List<HoldLine> rest = releaseLines(lockMaterials(lines, orderId), h -> orderId.equals(h.getOrderId()), lines, HoldStatus.RETURNED,
                this::recordReturn);
        if (!rest.isEmpty()) {
            reduceReleased(orderId, rest);
        }
    }

    /** 判退后实际退给供应商的数量独立记为已退货，部分退回时从原冻结量中拆出，保留同一入库单和检验单。 */
    private void recordReturn(WmsStockHold h, HoldLine taken) {
        if (h.getInspNo() == null || h.getStatus() == HoldStatus.SCRAPPING) {
            return;
        }
        // 正在冻结的整行退回已由 consume 改为已退货。原冻结量可能包含检验之前的退货或已让步的部分。
        if (h.getQty().compareTo(taken.qty()) == 0 || h.getHoldQty().compareTo(taken.qty()) == 0) {
            holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getStatus, HoldStatus.RETURNED)
                    .set(WmsStockHold::getHoldQty, taken.qty()).set(WmsStockHold::getSerialNos, joinSerials(taken.serialNos()))
                    .eq(WmsStockHold::getId, h.getId()));
            return;
        }
        h.setHoldQty(h.getHoldQty().subtract(taken.qty()));
        holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getHoldQty, h.getHoldQty())
                .eq(WmsStockHold::getId, h.getId()));
        insertHold(h, taken, HoldStatus.RETURNED, h.getSourceNo());
    }

    /**
     * 退回的货物没有冻结：同一订单手工放行过的不合格品视为先退（序列号物料按实物），核减还可以重新冻结的数量，
     * 之后判定报废、退货时不会冻结同库位后来入库的货物
     */
    private void reduceReleased(Long orderId, List<HoldLine> lines) {
        List<WmsStockHold> released = lockRows(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery().select(WmsStockHold::getId)
                .eq(WmsStockHold::getOrderId, orderId).eq(WmsStockHold::getStatus, HoldStatus.RELEASED).isNotNull(WmsStockHold::getReleaseTime)
                .isNotNull(WmsStockHold::getInspNo)
                .and(q -> q.isNull(WmsStockHold::getReleaseQty).or().gt(WmsStockHold::getReleaseQty, BigDecimal.ZERO))
                .in(WmsStockHold::getMaterialId, lines.stream().map(HoldLine::materialId).distinct().toList())));
        if (released.isEmpty()) {
            return;
        }
        // 同仓同批多次收货时，已结案的检验单不能再占用新一批的退货数量。
        List<String> inspections = released.stream().map(WmsStockHold::getInspNo).distinct().toList();
        Set<String> closed = new HashSet<>();
        guards.forEach(g -> closed.addAll(g.closedInspections(inspections)));
        // 历史处置放行没有记录放行数量，不能因部分退货将其余已处置的数量写成可重冻余额。
        List<String> legacy = released.stream().filter(h -> h.getReleaseQty() == null)
                .map(WmsStockHold::getInspNo).filter(no -> !closed.contains(no)).distinct().toList();
        Map<String, Set<String>> remarks = new HashMap<>();
        if (!legacy.isEmpty()) {
            guards.forEach(g -> remarks.putAll(g.dispositionRemarks(legacy)));
        }
        for (HoldLine l : lines) {
            BigDecimal remaining = l.qty();
            Set<String> serials = new LinkedHashSet<>(l.serialNos());
            for (WmsStockHold h : released) {
                if (remaining.signum() <= 0 || closed.contains(h.getInspNo())
                        || !canRefreeze(h, remarks.getOrDefault(h.getInspNo(), Set.of()))) {
                    continue;
                }
                BigDecimal left = refreezable(h);
                BigDecimal take = remaining.min(left);
                List<String> taken = List.of();
                if (l.serialNos().isEmpty()) {
                    if (!samePosition(h, l)) {
                        continue;
                    }
                } else {
                    // 序列号物料可能已移库，按物料和实际退回的序列号核减，不能让同一件重复抵扣。
                    if (!h.getMaterialId().equals(l.materialId()) || !h.getBatchNo().equals(l.batchNo())) {
                        continue;
                    }
                    List<String> own = new ArrayList<>(splitSerials(h.getSerialNos()));
                    taken = own.stream().filter(serials::contains).limit(take.longValue()).toList();
                    if (taken.isEmpty()) {
                        continue;
                    }
                    serials.removeAll(taken);
                    take = BigDecimal.valueOf(taken.size());
                    own.removeAll(taken);
                    h.setSerialNos(joinSerials(own));
                }
                h.setReleaseQty(left.subtract(take));
                holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getReleaseQty, h.getReleaseQty())
                        .set(!taken.isEmpty(), WmsStockHold::getSerialNos, h.getSerialNos()).eq(WmsStockHold::getId, h.getId()));
                recordReturn(h, new HoldLine(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), take, taken));
                remaining = remaining.subtract(take);
            }
        }
    }

    /** 已放行的冻结还可以重新冻结的数量。升级前放行的没有记录，按冻结时的数量 */
    private static BigDecimal refreezable(WmsStockHold h) {
        return h.getReleaseQty() == null ? h.getHoldQty() : h.getReleaseQty();
    }

    /** 锁定这些物料仍冻结的来料。有序列号时不限订单：一件实物可能同时是几条冻结的候选，要一起更新 */
    private List<WmsStockHold> lockMaterials(List<HoldLine> lines, Long orderId) {
        boolean serials = lines.stream().anyMatch(l -> !l.serialNos().isEmpty());
        return lockRows(holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery().select(WmsStockHold::getId)
                .in(WmsStockHold::getMaterialId, lines.stream().map(HoldLine::materialId).distinct().toList())
                .in(WmsStockHold::getStatus, HoldStatus.HOLDING)
                .isNotNull(WmsStockHold::getOrderId).eq(!serials && orderId != null, WmsStockHold::getOrderId, orderId)))
                .stream().filter(h -> h.getStatus().isHolding()).toList();
    }

    /**
     * @param scope 可以解冻的冻结行
     * @param taken 每次解冻时回调：解冻前的冻结行、本次解冻的数量和序列号
     * @return 没有对应冻结的部分
     */
    private List<HoldLine> releaseLines(List<WmsStockHold> locked, Predicate<WmsStockHold> scope, List<HoldLine> lines, HoldStatus done,
                              BiConsumer<WmsStockHold, HoldLine> taken) {
        List<WmsStockHold> holds = locked.stream().filter(scope)
                .sorted(Comparator.comparingInt(h -> h.getStatus() == HoldStatus.REJECTED ? 0
                        : h.getStatus() == HoldStatus.SCRAPPING ? 1 : 2)).toList();
        record Batch(String sourceNo, Long materialId, String batchNo) {}
        Map<Batch, WmsStockHold> changed = new LinkedHashMap<>();
        // 序列号物料只解冻退回的实物所在的冻结行，退回已检验合格的不能解冻其他待检品
        Map<Long, Set<String>> held = new HashMap<>();
        lines.stream().filter(l -> !l.serialNos().isEmpty()).map(HoldLine::materialId).distinct()
                .forEach(id -> withSerials(id, locked.stream().filter(h -> id.equals(h.getMaterialId())).toList())
                        .forEach(x -> held.put(x.hold().getId(), new LinkedHashSet<>(x.serials()))));
        List<HoldLine> missing = new ArrayList<>();
        for (HoldLine l : lines) {
            BigDecimal remaining = l.qty();
            Set<String> serials = new HashSet<>(l.serialNos());
            for (WmsStockHold h : holds) {
                if (remaining.signum() <= 0) {
                    break;
                }
                if (h.getQty().signum() <= 0 || !samePosition(h, l)) {
                    continue;
                }
                BigDecimal take = remaining.min(h.getQty());
                List<String> own = List.of();
                if (!l.serialNos().isEmpty()) {
                    own = serials.stream().filter(held.getOrDefault(h.getId(), Set.of())::contains)
                            .limit(take.longValue()).toList();
                    if (own.isEmpty()) {
                        continue;
                    }
                    own.forEach(serials::remove);
                    take = BigDecimal.valueOf(own.size());
                }
                List<Long> dependents = own.isEmpty() ? List.of() : coveredBy(h, Set.copyOf(own));
                if (holdMapper.consume(h.getId(), take, done) == 0) {
                    throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
                }
                if (!own.isEmpty()) {
                    // 退回的实物不再属于这次冻结，其余序列号继续冻结
                    Set<String> left = held.get(h.getId());
                    own.forEach(left::remove);
                    holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getSerialNos, String.join(",", left))
                            .eq(WmsStockHold::getId, h.getId()));
                    excludeTaken(h, own, locked, held);
                }
                taken.accept(h, new HoldLine(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), take, own));
                unfreeze(h, take, dependents);
                h.setQty(h.getQty().subtract(take));
                remaining = remaining.subtract(take);
                if (h.getStatus() == HoldStatus.PENDING) {
                    changed.put(new Batch(h.getSourceNo(), h.getMaterialId(), h.getBatchNo()), h);
                }
            }
            if (remaining.signum() > 0) {
                missing.add(new HoldLine(l.warehouseId(), l.locationId(), l.materialId(), l.batchNo(), remaining, List.copyOf(serials)));
            }
        }
        changed.values().forEach(h -> pendingChanged(h, holds));
        return missing;
    }

    /**
     * 分别报废、退货等拆分处置时，分不清哪几件，几条冻结保留相同的候选序列号。实物由其中一条办理后，不再是其他冻结的候选；
     * 其他冻结的候选已经不多于冻结数量的，说明这件必须留在那里，保持不变，由出库前的检查拒绝
     */
    private void excludeTaken(WmsStockHold used, List<String> own, List<WmsStockHold> locked, Map<Long, Set<String>> held) {
        for (WmsStockHold h : locked) {
            Set<String> candidates = held.get(h.getId());
            // 序列号只在同一物料内唯一
            if (h.getId().equals(used.getId()) || !h.getMaterialId().equals(used.getMaterialId()) || candidates == null || h.getQty().signum() <= 0) {
                continue;
            }
            boolean changed = false;
            for (String sn : own) {
                if (candidates.contains(sn) && BigDecimal.valueOf(candidates.size()).compareTo(h.getQty()) > 0) {
                    changed |= candidates.remove(sn);
                }
            }
            if (changed) {
                holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getSerialNos, String.join(",", candidates))
                        .eq(WmsStockHold::getId, h.getId()));
            }
        }
    }

    private void pendingChanged(WmsStockHold h, List<WmsStockHold> holds) {
        BigDecimal qty = holds.stream()
                .filter(row -> h.getSourceNo().equals(row.getSourceNo()) && h.getMaterialId().equals(row.getMaterialId())
                        && h.getBatchNo().equals(row.getBatchNo()) && row.getStatus() == HoldStatus.PENDING)
                .map(WmsStockHold::getQty).reduce(BigDecimal.ZERO, BigDecimal::add);
        eventPublisher.publishEvent(new IncomingHoldChanged(h.getSourceNo(), h.getMaterialId(), h.getBatchNo(), h.getPartnerId(), qty));
    }

    /** 出库前逐个核对序列号：来料待检、判退的实物仍冻结时，同库位有其他可用数量也不能发出 */
    public void checkSerialOutbound(List<StockChange> outgoing) {
        Map<Long, Set<String>> held = new HashMap<>();
        for (StockChange c : outgoing) {
            Set<String> serials = held.computeIfAbsent(c.materialId(), id -> incoming(id, false).stream()
                    .flatMap(x -> x.serials().stream()).collect(Collectors.toSet()));
            c.serialNos().stream().filter(serials::contains).findFirst().ifPresent(sn -> {
                throw new BizException("wms.error.serialIncomingHeld", sn);
            });
        }
    }

    /** 一条来料冻结记录及其仍冻结的序列号。部分让步、挑选后不能确定是哪几件时，序列号可能多于冻结数量，都视为冻结 */
    private record Incoming(WmsStockHold hold, Set<String> serials) {
    }

    /** 物料的全部来料冻结。旧记录没有保存序列号的，按入库单的序列号流水推断 */
    private List<Incoming> incoming(Long materialId, boolean lock) {
        List<WmsStockHold> holds = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getMaterialId, materialId).isNotNull(WmsStockHold::getOrderId)
                .in(WmsStockHold::getStatus, HoldStatus.HOLDING).orderByAsc(WmsStockHold::getId));
        if (lock) {
            holds = lockRows(holds).stream().filter(h -> h.getStatus().isHolding()).toList();
        }
        return withSerials(materialId, holds);
    }

    private List<Incoming> withSerials(Long materialId, List<WmsStockHold> holds) {
        if (holds.isEmpty()) {
            return List.of();
        }
        Map<Long, Set<String>> derived = holds.stream().allMatch(h -> h.getSerialNos() != null) ? Map.of()
                : holdMapper.selectHeldSerials(List.of(materialId)).stream().collect(Collectors.groupingBy(HeldSerial::getHoldId,
                Collectors.mapping(HeldSerial::getSerialNo, Collectors.toSet())));
        return holds.stream().map(h -> new Incoming(h, h.getSerialNos() == null ? derived.getOrDefault(h.getId(), Set.of())
                : Set.copyOf(splitSerials(h.getSerialNos())))).toList();
    }

    /** 逐件登记的出货判退（与来料冻结重叠的） */
    private static boolean identified(WmsStockHold h) {
        return h.getOrderId() == null && h.getSerialNos() != null;
    }

    /**
     * 由来料冻结 h 占用冻结数的出货判退行，须在减少 h 之前调用
     *
     * @param serials 本次解除的序列号，为空时不能确定，取 h 的全部序列号
     */
    private List<Long> coveredBy(WmsStockHold h, Set<String> serials) {
        if (h.getOrderId() == null) {
            return List.of();
        }
        List<WmsStockHold> rows = holdMapper.selectList(Wrappers.<WmsStockHold>lambdaQuery()
                .eq(WmsStockHold::getCovered, 1).in(WmsStockHold::getStatus, HoldStatus.HOLDING)
                .eq(WmsStockHold::getWarehouseId, h.getWarehouseId()).eq(WmsStockHold::getLocationId, h.getLocationId())
                .eq(WmsStockHold::getMaterialId, h.getMaterialId()).eq(WmsStockHold::getBatchNo, h.getBatchNo())
                .orderByAsc(WmsStockHold::getId));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<String> own = serials != null ? serials : incoming(h.getMaterialId(), false).stream()
                .filter(x -> x.hold().getId().equals(h.getId())).findFirst().map(Incoming::serials).orElse(Set.of());
        return rows.stream().filter(r -> own.contains(r.getSerialNos())).map(WmsStockHold::getId).toList();
    }

    /** 解除冻结数。同一实物还有出货判退的，冻结数转由出货判退占用，不放行 */
    private void unfreeze(WmsStockHold h, BigDecimal qty, List<Long> dependents) {
        if (Integer.valueOf(1).equals(h.getCovered())) {
            return;
        }
        BigDecimal left = qty;
        for (Long id : dependents) {
            if (left.compareTo(BigDecimal.ONE) >= 0 && holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate().set(WmsStockHold::getCovered, 0)
                    .eq(WmsStockHold::getId, id).eq(WmsStockHold::getCovered, 1).in(WmsStockHold::getStatus, HoldStatus.HOLDING)) == 1) {
                left = left.subtract(BigDecimal.ONE);
            }
        }
        if (left.signum() > 0 && stockMapper.unfreeze(h.getWarehouseId(), h.getLocationId(), h.getMaterialId(), h.getBatchNo(), left) == 0) {
            throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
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

    /** 检验合格、处理单处置的放行，不能再重新冻结 */
    private void release(WmsStockHold h, String inspNo, String remark) {
        release(h, inspNo, remark, BigDecimal.ZERO);
    }

    /** @param refreezable 之后判定报废、退货时可以重新冻结的数量 */
    private void release(WmsStockHold h, String inspNo, String remark, BigDecimal refreezable) {
        List<Long> dependents = coveredBy(h, null);
        if (holdMapper.update(Wrappers.<WmsStockHold>lambdaUpdate()
                .set(WmsStockHold::getStatus, HoldStatus.RELEASED)
                .set(WmsStockHold::getQty, BigDecimal.ZERO)
                .set(WmsStockHold::getReleaseQty, refreezable)
                .set(inspNo != null, WmsStockHold::getInspNo, inspNo)
                .set(remark != null, WmsStockHold::getRemark, remark)
                .set(WmsStockHold::getReleaseBy, SecurityUtils.getUserIdOrNull())
                .set(WmsStockHold::getReleaseTime, LocalDateTime.now())
                .eq(WmsStockHold::getId, h.getId())
                .eq(WmsStockHold::getQty, h.getQty())
                .in(WmsStockHold::getStatus, HoldStatus.HOLDING)) == 0) {
            throw new BizException("wms.error.frozenStockHasChangedRefreshTry");
        }
        unfreeze(h, h.getQty(), dependents);
    }
}
