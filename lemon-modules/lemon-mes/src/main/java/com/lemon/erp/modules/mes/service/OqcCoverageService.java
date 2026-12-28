package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesOqcLotMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.service.OqcLedger.Freeze;
import com.lemon.erp.modules.mes.service.OqcLedger.Slot;
import com.lemon.erp.modules.scm.service.ScmQueryService;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.service.StockHoldService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.mes.service.OqcLedger.serials;

/**
 * 出货检验的实物台账（{@link MesOqcLot}）：按发货通知、仓库、库位、物料、批次记录检验过的产品由谁放行、在哪张处理单中待处置。
 * 数量管理按库位分配，序列号管理在录入时确定本次送检实物，确认和待检任务使用同一个范围。
 * 放行结论与冻结责任独立。复检不解除原单的冻结，判退先撤回结论，再只冻结尚未由其他处理单负责的数量。
 * 部分处置没有指定序列号的，按库位保留可能涉及的实物和实际剩余冻结数，不能任选几件作为放行或冻结对象。
 * 各方法须在事务中、锁定发货通知（{@link #lock}）之后调用，与拣货、出库、取消依次处理
 */
@Service
@RequiredArgsConstructor
class OqcCoverageService {

    private final MesInspectionMapper inspectionMapper;
    private final MesOqcLotMapper lotMapper;
    private final ScmQueryService scmQueryService;
    private final StockHoldService holdService;
    private final OqcSerialHolds serialHolds;

    record Key(Long materialId, String batchNo) {

        static Key of(Long materialId, String batchNo) {
            return new Key(materialId, StringUtils.hasText(batchNo) ? batchNo.trim() : "");
        }
    }

    /** 按主键顺序锁定发货通知；涉及工单的先锁定工单 */
    void lock(Collection<String> deliveryNos) {
        scmQueryService.lockDeliveries(deliveryNos.stream().filter(Objects::nonNull).distinct().toList());
    }

    /**
     * 报废、返工可能使别单的放行失效。先收集同物料未完成的通知，连同原单一起按主键锁定，
     * 再锁物料。若等待期间新增通知，回滚重试，不在持有物料锁时反向等待新通知。
     */
    List<String> lockDisposition(String sourceNo, Long materialId) {
        Set<String> scope = new TreeSet<>(scmQueryService.openDeliveries(materialId));
        scope.add(sourceNo);
        lock(scope);
        serialHolds.lock(materialId);
        List<String> open = scmQueryService.openDeliveries(materialId);
        if (!scope.containsAll(open)) {
            throw new BizException("mes.error.oqcDeliveryScopeChanged");
        }
        return open;
    }

    /** 复检通过但仍不能确定是哪几件待处置的，不能抵作出库放行 */
    Map<Key, BigDecimal> passed(String deliveryNo) {
        // 当前通知已锁定。跨通知的冻结在 StockService 实际扣减前持锁复核。
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper, false);
        Map<Key, BigDecimal> map = new HashMap<>();
        new Pick(deliveryNo).slots.forEach((slot, qty) -> {
            if (!lots.blocked(slot)) {
                map.merge(slot.key(), qty.min(lots.passed(slot)), BigDecimal::add);
            }
        });
        return map;
    }

    /** 对同一份拣货和台账核算有效草稿。序列号取并集，只抵扣尚无结论的实物 */
    Map<Key, BigDecimal> uninspected(String deliveryNo, List<MesInspection> open) {
        Pick pick = new Pick(deliveryNo);
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        Map<Key, BigDecimal> need = new LinkedHashMap<>();
        Set<Slot> covered = new HashSet<>();
        for (MesInspection i : open) {
            Key key = Key.of(i.getMaterialId(), i.getBatchNo());
            if (i.getStatus() != InspectionStatus.DRAFT || pick.invalid.contains(key) || !pick.snapshot(key).equals(i.getPickSnapshot())) {
                continue;
            }
            Map<Slot, BigDecimal> picked = pick.of(key);
            if (serialized(picked)) {
                covered.addAll(recordedTargets(i, picked, lots));
            } else if (i.getInspectSerials() == null && !picked.isEmpty()) {
                need.merge(key, i.getInspectQty().negate(), BigDecimal::add);
            }
        }
        pick.slots.forEach((slot, qty) -> need.merge(slot.key(), covered.contains(slot) ? BigDecimal.ZERO
                : qty.subtract(lots.concluded(slot)).max(BigDecimal.ZERO), BigDecimal::add));
        return need;
    }

    /**
     * 送检的批次：没有填写、拣货只有一个批次时取该批次，有多个批次时须指明。没有批次管理的物料返回空
     */
    String batchOf(String deliveryNo, Long materialId, String batchNo) {
        if (StringUtils.hasText(batchNo)) {
            return batchNo.trim();
        }
        List<String> batches = new Pick(deliveryNo).slots.keySet().stream().map(Slot::key).filter(k -> k.materialId().equals(materialId))
                .map(Key::batchNo).distinct().sorted().toList();
        if (batches.isEmpty() || batches.contains("")) {
            return null;
        }
        if (batches.size() > 1) {
            throw new BizException("mes.error.oqcBatchRequired", String.join("、", batches)); // i18n-ignore
        }
        return batches.get(0);
    }

    /** 完整拣货用于判断是否换货；实际送检集合用于限定本单可以改变的实物 */
    void prepare(MesInspection i, Key key, BigDecimal qty, boolean serialManaged) {
        String deliveryNo = i.getSourceNo();
        QcResult result = i.getResult();
        Pick pick = new Pick(deliveryNo);
        Map<Slot, BigDecimal> picked = pick.of(key);
        if (serialManaged) {
            // 新增通知即使不在正在处置的锁定范围中，也只能在处置前或处置后完整录入草稿。
            serialHolds.lock(key.materialId());
        }
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        check(deliveryNo, picked, lots, qty, result);
        if (pick.invalid.contains(key) || (serialManaged && picked.keySet().stream().anyMatch(s -> s.serialNo().isEmpty()))) {
            throw new BizException("mes.error.oqcSerialPick");
        }
        i.setPickSnapshot(pick.snapshot(key));
        if (serialized(picked)) {
            lots.checkIdentified(picked.keySet());
            Set<Slot> target = targets(picked, lots, qty, result);
            if (target == null) {
                throw new BizException("mes.error.oqcSerialPartial", eligible(picked, lots, result).size(), fresh(picked, lots).size());
            }
            i.setInspectSerials(serials(target));
        }
    }

    private static boolean serialized(Map<Slot, BigDecimal> picked) {
        return picked.keySet().stream().anyMatch(s -> !s.serialNo().isEmpty());
    }

    /** 只有数量能唯一确定实物时才接受。判退可以覆盖全部，合格只能覆盖尚未放行的；两者都可只检全部未检件 */
    private static Set<Slot> targets(Map<Slot, BigDecimal> picked, OqcLedger lots, BigDecimal qty, QcResult result) {
        Set<Slot> fresh = fresh(picked, lots);
        if (qty.compareTo(BigDecimal.valueOf(fresh.size())) == 0) {
            return fresh;
        }
        Set<Slot> all = eligible(picked, lots, result);
        return qty.compareTo(BigDecimal.valueOf(all.size())) == 0 ? all : null;
    }

    /** 录入后只核对已保存的目标。别的实物变为未检时，既不替换本单目标，也不使本单失效 */
    private static Set<Slot> recordedTargets(MesInspection i, Map<Slot, BigDecimal> picked, OqcLedger lots) {
        if (i.getInspectSerials() == null) {
            return Set.of();
        }
        Set<String> recorded = i.getInspectSerials().lines().collect(Collectors.toSet());
        Set<Slot> target = picked.keySet().stream().filter(slot -> recorded.contains(slot.serialNo()))
                .filter(slot -> i.getResult() == QcResult.FAIL || lots.passed(slot).signum() == 0).collect(Collectors.toSet());
        return target.size() == recorded.size() && i.getInspectQty().compareTo(BigDecimal.valueOf(target.size())) == 0
                ? target : Set.of();
    }

    private static Set<Slot> eligible(Map<Slot, BigDecimal> picked, OqcLedger lots, QcResult result) {
        return picked.keySet().stream().filter(s -> result == QcResult.FAIL || lots.passed(s).signum() == 0).collect(Collectors.toSet());
    }

    private static Set<Slot> fresh(Map<Slot, BigDecimal> picked, OqcLedger lots) {
        return picked.keySet().stream().filter(s -> lots.concluded(s).signum() == 0).collect(Collectors.toSet());
    }

    /**
     * 确认检验单：更新台账，不合格的冻结库存，没有冻结的数量记入检验单。状态变为已确认之前调用
     *
     * @return 不合格时新冻结的数量，按此生成处理单
     */
    BigDecimal confirm(MesInspection i) {
        String batch = batchOf(i.getSourceNo(), i.getMaterialId(), i.getBatchNo());
        if (batch != null && !batch.equals(i.getBatchNo())) {
            // 以前没有填写批次的检验单
            i.setBatchNo(batch);
            inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getBatchNo, batch).eq(MesInspection::getId, i.getId()));
        }
        Key key = Key.of(i.getMaterialId(), i.getBatchNo());
        Pick pick = new Pick(i.getSourceNo());
        if (i.getInspectSerials() != null) {
            // 复检合格也可能把候选冻结转为逐件冻结。
            serialHolds.lock(i.getMaterialId());
        }
        OqcLedger lots = new OqcLedger(i.getSourceNo(), lotMapper);
        Map<Slot, BigDecimal> picked = pick.of(key);
        boolean changed = pick.invalid.contains(key) || !pick.snapshot(key).equals(i.getPickSnapshot());
        boolean serialDraft = serialized(picked) || (i.getPickSnapshot() != null && i.getPickSnapshot().contains("\n"));
        // 旧草稿没有送检范围，判退或处置作废的合格草稿没有有效快照
        if ((serialDraft && i.getInspectSerials() == null) || (i.getInspectSerials() != null && i.getPickSnapshot() == null)) {
            throw new BizException("mes.error.oqcTargetsChanged", i.getInspNo());
        }
        if (!changed && serialized(picked)) {
            Set<Slot> target = recordedTargets(i, picked, lots);
            if (target.isEmpty()) {
                throw new BizException("mes.error.oqcTargetsChanged", i.getInspNo());
            }
            picked.keySet().retainAll(target);
            serialHolds.checkStock(key.materialId(), target);
            lots.checkIdentified(target);
        }
        if (i.getResult() != QcResult.FAIL) {
            if (changed) {
                throw new BizException("mes.error.oqcPickChanged", i.getInspNo());
            }
            check(i.getSourceNo(), picked, lots, i.getInspectQty(), i.getResult());
            pass(i, picked, lots);
            lots.resolveRechecked(picked.keySet());
            return BigDecimal.ZERO;
        }
        if (i.getInspectSerials() != null) {
            invalidate(key.materialId(), List.of(i.getSourceNo()), Set.copyOf(i.getInspectSerials().lines().toList()));
        }
        BigDecimal handled = BigDecimal.ZERO;
        List<HoldLine> frozen = List.of();
        if (!pick.slots.isEmpty()) {
            if (changed) {
                // 不能确定不合格的是否还在拣货中：检验过的产品原来放行的失效，须重新检验；仍待处置的由原处理单继续处置
                Predicate<Slot> inspected = inspected(i);
                List<Slot> slots = lots.slots().stream().filter(s -> s.key().equals(key) && inspected.test(s)).toList();
                slots.forEach(s -> revoke(lots, s, lots.passed(s)));
                handled = i.getInspectQty().min(Decimals.sum(slots, lots::total));
            } else {
                check(i.getSourceNo(), picked, lots, i.getInspectQty(), i.getResult());
                List<Freeze> plan = reject(i, picked, lots);
                handled = i.getInspectQty().subtract(Decimals.sum(plan, Freeze::qty));
                frozen = hold(i, lots, plan);
            }
        }
        BigDecimal own = Decimals.sum(frozen, HoldLine::qty);
        i.setUnfrozenQty(i.getInspectQty().subtract(handled).subtract(own));
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getUnfrozenQty, i.getUnfrozenQty())
                .set(MesInspection::getRevokedQty, i.getInspectQty().subtract(own)).eq(MesInspection::getId, i.getId()));
        return own;
    }

    /** 处理单执行处置、录入挑选结果之前：待处置的产品以处理结果为准，其中复检合格的不再放行 */
    void disposing(Long inspectionId, String deliveryNo, Long materialId) {
        serialHolds.lock(materialId);
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        Map<Key, Set<String>> affected = new HashMap<>();
        for (MesOqcLot l : lots.of(x -> inspectionId.equals(x.getNcrInspectionId()))) {
            Slot slot = Slot.of(l);
            lots.clearRejections(l);
            if (l.getInspectionId() != null) {
                addRevoked(l.getInspectionId(), l.getQty());
                lots.move(l, l.getQty(), null, inspectionId);
            }
            if (!slot.serialNo().isEmpty()) {
                affected.computeIfAbsent(slot.key(), k -> new HashSet<>()).add(slot.serialNo());
            } else {
                // 数量冻结没有逐件的 ncrInspectionId。撤销候选范围内的复检，不能影响同库位其他实物。
                for (Slot candidate : lots.candidates(l)) {
                    affected.computeIfAbsent(slot.key(), k -> new HashSet<>()).add(candidate.serialNo());
                    revoke(lots, candidate, lots.passed(candidate));
                }
            }
        }
        affected.forEach((key, serials) -> invalidate(key.materialId(), List.of(deliveryNo), serials));
    }

    /** 供挑选录入时选择。执行时持锁重新核对 */
    List<String> sortSerials(Long inspectionId) {
        return lotMapper.selectList(Wrappers.<MesOqcLot>lambdaQuery().eq(MesOqcLot::getNcrInspectionId, inspectionId)
                        .ne(MesOqcLot::getSerialNo, "")).stream()
                .map(MesOqcLot::getSerialNo).sorted().toList();
    }

    /** 操作员指定挑选合格的实物，先按原单核对，按实际所在库位解冻 */
    List<HoldLine> selected(Long inspectionId, String deliveryNo, BigDecimal qty, Set<String> selected) {
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        Map<Slot, BigDecimal> byStock = new LinkedHashMap<>();
        Set<String> found = new HashSet<>();
        for (MesOqcLot l : lots.of(x -> inspectionId.equals(x.getNcrInspectionId()) && selected.contains(x.getSerialNo()))) {
            if (!found.add(l.getSerialNo()) || l.getQty().compareTo(BigDecimal.ONE) != 0) {
                throw new BizException("mes.error.oqcSortSerials");
            }
            byStock.merge(Slot.of(l).stock(), BigDecimal.ONE, BigDecimal::add);
        }
        if (!found.equals(selected) || qty.compareTo(BigDecimal.valueOf(found.size())) != 0) {
            throw new BizException("mes.error.oqcSortSerials");
        }
        return byStock.entrySet().stream().map(e -> e.getKey().line(e.getValue())).toList();
    }

    /** 按库存实际放行的库位结转。整组处置或指定实物时逐件结转，否则只减少冻结数量 */
    Set<String> disposed(Long inspectionId, String deliveryNo, List<HoldLine> released, boolean pass, Set<String> selected) {
        Set<String> withdrawn = new HashSet<>();
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        for (HoldLine line : released) {
            Slot stock = Slot.of(line);
            List<MesOqcLot> rows = lots.of(x -> stock.equals(Slot.of(x).stock()) && inspectionId.equals(x.getNcrInspectionId())
                    && (selected.isEmpty() || selected.contains(x.getSerialNo())));
            BigDecimal remaining = Decimals.sum(rows, MesOqcLot::getQty).subtract(line.qty());
            boolean serial = rows.stream().anyMatch(l -> !l.getSerialNo().isEmpty() || l.getCandidateSerials() != null);
            if (serial && (line.qty().stripTrailingZeros().scale() > 0 || remaining.signum() < 0)) {
                throw new BizException("mes.error.oqcSortSerials");
            }
            if (!pass && serial) {
                // 按本次解冻的库位追溯。未明确序列号的部分处置保留全部候选，不能任意指定报废件。
                rows.forEach(row -> lots.candidates(row).forEach(unit -> withdrawn.add(unit.serialNo())));
            }
            if (serial && remaining.signum() > 0) {
                Set<Slot> candidates = new HashSet<>();
                for (MesOqcLot row : rows) {
                    candidates.addAll(lots.candidates(row));
                    lots.remove(row, row.getQty());
                }
                lots.addGroup(stock, inspectionId, remaining, candidates);
                continue;
            }
            BigDecimal left = line.qty();
            for (MesOqcLot l : rows) {
                BigDecimal part = left.min(l.getQty());
                // 之前已部分处置、没有逐件身份的，不能用最后一次让步放行整个候选范围
                lots.move(l, part, pass && l.getCandidateSerials() == null ? inspectionId : null, null);
                left = left.subtract(part);
            }
        }
        return withdrawn;
    }

    /** 已锁定相关通知和物料。按实物身份撤销历史放行，不受当前拣货、原库位和批次限制 */
    Set<String> withdraw(Long materialId, Set<String> serials, List<String> deliveries) {
        Set<String> affected = new TreeSet<>();
        if (serials.isEmpty() || deliveries.isEmpty()) {
            return affected;
        }
        Map<Long, BigDecimal> revoked = new TreeMap<>();
        for (MesOqcLot row : lotMapper.selectReleased(materialId, deliveries, serials)) {
            revoked.merge(row.getInspectionId(), row.getQty(), BigDecimal::add);
            // 放行与冻结责任分开。撤回结论不能解除另一张处理单的冻结。
            if (row.getNcrInspectionId() == null) {
                lotMapper.deleteById(row.getId());
            } else {
                lotMapper.update(Wrappers.<MesOqcLot>lambdaUpdate().set(MesOqcLot::getInspectionId, null).eq(MesOqcLot::getId, row.getId()));
            }
            affected.add(row.getDeliveryNo());
        }
        revoked.forEach(this::addRevoked);
        affected.addAll(invalidate(materialId, deliveries, serials));
        return affected;
    }

    /** 处理单取消（误判）：复检合格的继续有效，其余的重新检验 */
    void cancelled(Long inspectionId, String deliveryNo, Long materialId) {
        serialHolds.lock(materialId);
        OqcLedger lots = new OqcLedger(deliveryNo, lotMapper);
        for (MesOqcLot l : lots.of(x -> inspectionId.equals(x.getNcrInspectionId()))) {
            lots.clearRejections(l);
            lots.move(l, l.getQty(), l.getInspectionId(), null);
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 检验合格：各库位先对应还没有检验的，再对应待处置的 */
    private void pass(MesInspection i, Map<Slot, BigDecimal> picked, OqcLedger lots) {
        BigDecimal left = i.getInspectQty();
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            BigDecimal part = left.min(e.getValue().subtract(lots.total(e.getKey())).max(BigDecimal.ZERO));
            lots.add(e.getKey(), i.getId(), null, part);
            left = left.subtract(part);
        }
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal room = left.min(e.getValue().subtract(lots.passed(e.getKey())).max(BigDecimal.ZERO));
            for (MesOqcLot l : lots.of(x -> Slot.of(x).equals(e.getKey()) && x.getInspectionId() == null)) {
                BigDecimal part = room.min(l.getQty());
                lots.move(l, part, i.getId(), l.getNcrInspectionId());
                room = room.subtract(part);
                left = left.subtract(part);
            }
        }
    }

    /** 撤回送检范围内的放行，按处理单已有冻结计算本次需要补冻的数量 */
    private List<Freeze> reject(MesInspection inspection, Map<Slot, BigDecimal> picked, OqcLedger lots) {
        Map<Slot, BigDecimal> rejected = new LinkedHashMap<>();
        BigDecimal left = inspection.getInspectQty();
        // 减少拣货后放行的可能多于现在拣出的：多出的产品已经不在拣货中，不能用来抵消现在判为不合格的
        picked.forEach((slot, n) -> revoke(lots, slot, lots.passed(slot).subtract(n)));
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            BigDecimal part = left.min(e.getValue().subtract(lots.total(e.getKey())).max(BigDecimal.ZERO));
            rejected.merge(e.getKey(), part, BigDecimal::add);
            left = left.subtract(part);
        }
        // 依次：复检合格、仍由原处理单冻结的，其他合格的，让步接收、挑选合格的
        for (Slot slot : picked.keySet()) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal part = revokeRechecked(lots, slot, left);
            left = left.subtract(part);
        }
        for (Slot slot : picked.keySet()) {
            if (left.signum() == 0) {
                break;
            }
            BigDecimal part = revokePassed(lots, slot, left);
            rejected.merge(slot, part, BigDecimal::add);
            left = left.subtract(part);
        }
        if (inspection.getInspectSerials() != null) {
            // 本单的放行必须先撤回。别单的冻结只能抵扣新增冻结，不能抵扣本单的判退。
            serialHolds.excludeHeld(inspection.getSourceNo(), inspection.getMaterialId(), rejected);
        }
        return lots.plan(rejected);
    }

    /** 冻结不合格的库存（冻结记录按库存位置，不区分序列号），记入台账；返回实际冻结的 */
    private List<HoldLine> hold(MesInspection i, OqcLedger lots, List<Freeze> plan) {
        Map<Slot, BigDecimal> stocks = new LinkedHashMap<>();
        plan.stream().filter(f -> f.qty().signum() > 0).forEach(f -> stocks.merge(f.slot().stock(), f.qty(), BigDecimal::add));
        List<HoldLine> frozen = holdService.holdRejected(i.getSourceNo(), i.getInspNo(),
                stocks.entrySet().stream().map(e -> e.getKey().line(e.getValue())).toList());
        Map<Slot, BigDecimal> left = new HashMap<>();
        frozen.forEach(l -> left.put(Slot.of(l), l.qty()));
        for (Freeze f : plan) {
            Slot stock = f.slot().stock();
            BigDecimal part = f.qty().min(left.getOrDefault(stock, BigDecimal.ZERO));
            lots.freeze(f, i.getId(), part);
            left.merge(stock, part.negate(), BigDecimal::add);
        }
        return frozen;
    }

    /** 撤回某库位放行的数量 */
    private void revoke(OqcLedger lots, Slot slot, BigDecimal qty) {
        if (qty.signum() > 0) {
            revokePassed(lots, slot, qty.subtract(revokeRechecked(lots, slot, qty)));
        }
    }

    /** 撤回复检合格的，回到原处理单；返回撤回的数量 */
    private BigDecimal revokeRechecked(OqcLedger lots, Slot slot, BigDecimal qty) {
        BigDecimal left = qty;
        for (MesOqcLot l : lots.of(x -> Slot.of(x).equals(slot) && x.getInspectionId() != null && x.getNcrInspectionId() != null)) {
            BigDecimal part = left.min(l.getQty());
            addRevoked(l.getInspectionId(), part);
            lots.move(l, part, null, l.getNcrInspectionId());
            left = left.subtract(part);
        }
        return qty.subtract(left);
    }

    /** 撤回其他放行的（不在处理单中），返回撤回的数量 */
    private BigDecimal revokePassed(OqcLedger lots, Slot slot, BigDecimal qty) {
        BigDecimal left = qty;
        for (MesOqcLot l : lots.of(x -> Slot.of(x).equals(slot) && x.getInspectionId() != null && x.getNcrInspectionId() == null)) {
            BigDecimal part = left.min(l.getQty());
            addRevoked(l.getInspectionId(), part);
            lots.remove(l, part);
            left = left.subtract(part);
        }
        return qty.subtract(left);
    }

    /** 送检数量不超过拣货数量；合格的，合计也不超过拣货数量 */
    private void check(String deliveryNo, Map<Slot, BigDecimal> picked, OqcLedger lots, BigDecimal qty, QcResult result) {
        BigDecimal total = Decimals.sum(picked.values(), v -> v);
        if (total.signum() == 0) {
            throw new BizException("mes.error.deliveryNotPicked", deliveryNo);
        }
        if (qty.compareTo(total) > 0) {
            throw new BizException("mes.error.lotQuantityExceedsPicked", plain(total));
        }
        if (result != QcResult.FAIL) {
            BigDecimal passed = Decimals.sum(picked.keySet(), s -> picked.get(s).min(lots.passed(s)));
            if (passed.add(qty).compareTo(total) > 0) {
                throw new BizException("mes.error.oqcPassExceedsPicked", plain(total), plain(passed));
            }
        }
    }

    /** 改拣后确认判退，只撤回实际送检实物的放行 */
    private static Predicate<Slot> inspected(MesInspection i) {
        if (i.getInspectSerials() != null) {
            Set<String> target = i.getInspectSerials().lines().collect(Collectors.toSet());
            return s -> target.contains(s.serialNo());
        }
        if (!StringUtils.hasText(i.getPickSnapshot())) {
            return s -> true;
        }
        Set<Long> ids = Arrays.stream(i.getPickSnapshot().split("\n", 2)[0].split(",")).filter(StringUtils::hasText)
                .map(x -> Long.valueOf(x.substring(0, x.indexOf(':')))).collect(Collectors.toSet());
        return s -> ids.contains(s.locationId()) && s.serialNo().isEmpty();
    }

    /** 判退、处置之后，即使同一件又回到未检状态，也不能用在此之前录入的合格草稿放行 */
    private Set<String> invalidate(Long materialId, List<String> deliveries, Set<String> serials) {
        if (serials.isEmpty()) {
            return Set.of();
        }
        List<MesInspection> drafts = inspectionMapper.selectOqcPassDrafts(materialId, deliveries).stream()
                .filter(i -> i.getInspectSerials().lines().anyMatch(serials::contains)).toList();
        if (!drafts.isEmpty()) {
            inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getPickSnapshot, null)
                    .in(MesInspection::getId, drafts.stream().map(MesInspection::getId).toList()));
        }
        return drafts.stream().map(MesInspection::getSourceNo).collect(Collectors.toSet());
    }

    /** 发货通知现在的拣货：各库存位置的数量，序列号管理的每件一个位置 */
    private class Pick {

        private final Map<Slot, BigDecimal> slots = new LinkedHashMap<>();

        private final Set<Key> invalid = new HashSet<>();

        Pick(String deliveryNo) {
            Map<Long, Set<String>> seen = new HashMap<>();
            scmQueryService.pickedLines(deliveryNo).forEach(l -> {
                Slot slot = Slot.of(l.stock());
                if (l.serials().isEmpty()) {
                    slots.merge(slot, l.stock().qty(), BigDecimal::add);
                } else {
                    Set<String> used = seen.computeIfAbsent(slot.key().materialId(), id -> new HashSet<>());
                    if (l.stock().qty().compareTo(BigDecimal.valueOf(l.serials().size())) != 0) {
                        invalid.add(slot.key());
                    }
                    for (String no : l.serials()) {
                        if (no.length() > 64 || !used.add(no)) {
                            invalid.add(slot.key());
                        }
                        slots.put(slot.serial(no), BigDecimal.ONE);
                    }
                }
            });
        }

        Map<Slot, BigDecimal> of(Key key) {
            Map<Slot, BigDecimal> map = new LinkedHashMap<>(slots);
            map.keySet().removeIf(s -> !s.key().equals(key));
            return map;
        }

        /** 第一行为各库位的数量（库位:数量，逗号分隔），之后每行库位:序列号 */
        String snapshot(Key key) {
            Map<Long, BigDecimal> locations = new TreeMap<>();
            Set<String> lines = new TreeSet<>();
            of(key).forEach((slot, qty) -> {
                locations.merge(slot.locationId(), qty, BigDecimal::add);
                if (!slot.serialNo().isEmpty()) {
                    lines.add("\n" + slot.locationId() + ":" + slot.serialNo());
                }
            });
            return locations.entrySet().stream().map(e -> e.getKey() + ":" + plain(e.getValue())).collect(Collectors.joining(",")) + String.join("", lines);
        }
    }

    /** 检验单不再决定的数量，用于显示 */
    private void addRevoked(Long inspectionId, BigDecimal qty) {
        if (qty.signum() > 0) {
            MesInspection i = inspectionMapper.selectForUpdate(inspectionId);
            inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getRevokedQty, Decimals.nz(i.getRevokedQty()).add(qty))
                    .eq(MesInspection::getId, inspectionId));
        }
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
