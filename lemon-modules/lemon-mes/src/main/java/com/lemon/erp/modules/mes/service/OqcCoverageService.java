package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesOqcLotMapper;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.scm.service.ScmQueryService;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.service.StockHoldService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 出货检验的实物台账（{@link MesOqcLot}）：按发货通知、仓库、库位、物料、批次记录检验过的产品由谁放行、在哪张处理单中待处置。
 * 每件产品只在一行中，没有记录的是还没有检验的：
 * <ul>
 *     <li>检验合格：先对应还没有检验的拣货，再对应待处置的（复检，库存仍由原处理单冻结）</li>
 *     <li>检验不合格：先对应还没有检验的，再撤回已经放行的，最后是仍待处置的。复检合格、待处置的由原处理单继续处置，其余在所在的库位冻结、生成新的处理单</li>
 *     <li>处置：只影响该处理单冻结的产品，让步接收、挑选合格的改为放行，报废、返工的移出台账</li>
 *     <li>出库：每个库位放行的数量不超过该库位的拣货数量，移出拣货的库位不能抵用</li>
 * </ul>
 * 检验单只填写批次，录入时记录各库位的拣货数量（{@link MesInspection#getPickSnapshot()}）。确认前重新拣货、库位或数量变化的，检验单失效：
 * 合格的须重新录入；不合格的只登记，原库位已经放行的失效，不冻结现在拣出的产品。
 * 序列号管理的物料按序列号逐件记录。检验单、处理单只有数量，没有记录是哪几件，因此送检数量须为全部拣出的或全部还没有检验结论的；
 * 处置了一部分的，不能确定是哪几件，都移出台账，须重新检验。
 * 各方法须在事务中、锁定发货通知（{@link #lock}）之后调用，与拣货、出库、取消依次处理
 */
@Service
@RequiredArgsConstructor
class OqcCoverageService {

    private final MesInspectionMapper inspectionMapper;
    private final MesOqcLotMapper lotMapper;
    private final ScmQueryService scmQueryService;
    private final StockHoldService holdService;

    record Key(Long materialId, String batchNo) {

        static Key of(Long materialId, String batchNo) {
            return new Key(materialId, StringUtils.hasText(batchNo) ? batchNo.trim() : "");
        }
    }

    /** 库存位置；序列号管理的为其中一件，其他的序列号为空串 */
    private record Slot(Long warehouseId, Long locationId, Key key, String serialNo) {

        static Slot of(HoldLine l) {
            return new Slot(l.warehouseId(), l.locationId(), Key.of(l.materialId(), l.batchNo()), "");
        }

        Slot serial(String no) {
            return new Slot(warehouseId, locationId, key, no);
        }

        /** 所在的库存位置，不区分序列号 */
        Slot stock() {
            return serial("");
        }

        static Slot of(MesOqcLot l) {
            return new Slot(l.getWarehouseId(), l.getLocationId(), Key.of(l.getMaterialId(), l.getBatchNo()), l.getSerialNo());
        }

        HoldLine line(BigDecimal qty) {
            return new HoldLine(warehouseId, locationId, key.materialId(), key.batchNo(), qty);
        }
    }

    /** 按单号顺序锁定发货通知；涉及工单的先锁定工单 */
    void lock(Collection<String> deliveryNos) {
        deliveryNos.stream().filter(Objects::nonNull).distinct().sorted().forEach(scmQueryService::lockDelivery);
    }

    /** 当前拣货中可以出库的数量，按物料、批次合计 */
    Map<Key, BigDecimal> passed(String deliveryNo) {
        Pick pick = new Pick(deliveryNo);
        return passed(pick.slots, new Lots(deliveryNo));
    }

    /** 当前拣货中还没有检验结论（合格、不合格待处置）的数量，按物料、批次合计 */
    Map<Key, BigDecimal> uninspected(String deliveryNo) {
        Pick pick = new Pick(deliveryNo);
        Lots lots = new Lots(deliveryNo);
        Map<Key, BigDecimal> map = new LinkedHashMap<>();
        pick.slots.forEach((slot, qty) -> map.merge(slot.key(), qty.subtract(lots.total(slot)).max(BigDecimal.ZERO), BigDecimal::add));
        return map;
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

    /** 录入检验单：校验数量，记录各库位的拣货数量、序列号 */
    void prepare(MesInspection i, String deliveryNo, Key key, BigDecimal qty, QcResult result) {
        Pick pick = new Pick(deliveryNo);
        check(deliveryNo, pick.of(key), new Lots(deliveryNo), qty, result);
        i.setPickSnapshot(pick.snapshot(key));
    }

    /** 录入检验单之后拣货没有变化：各库位的数量、序列号都相同。没有记录的（以前的检验单）视为已变化 */
    boolean matchesPick(MesInspection i) {
        return new Pick(i.getSourceNo()).snapshot(Key.of(i.getMaterialId(), i.getBatchNo())).equals(i.getPickSnapshot());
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
        Lots lots = new Lots(i.getSourceNo());
        Map<Slot, BigDecimal> picked = pick.of(key);
        boolean changed = !pick.snapshot(key).equals(i.getPickSnapshot());
        if (i.getResult() != QcResult.FAIL) {
            if (changed) {
                throw new BizException("mes.error.oqcPickChanged", i.getInspNo());
            }
            check(i.getSourceNo(), picked, lots, i.getInspectQty(), i.getResult());
            pass(i, picked, lots);
            return BigDecimal.ZERO;
        }
        BigDecimal handled = BigDecimal.ZERO;
        List<HoldLine> frozen = List.of();
        if (!pick.slots.isEmpty()) {
            if (changed) {
                // 不能确定不合格的是否还在拣货中：检验过的产品原来放行的失效，须重新检验；仍待处置的由原处理单继续处置
                List<Slot> slots = lots.slots().stream().filter(s -> s.key().equals(key) && inspected(i).test(s)).toList();
                slots.forEach(s -> revoke(lots, s, lots.passed(s)));
                handled = i.getInspectQty().min(Decimals.sum(slots, lots::total));
            } else {
                check(i.getSourceNo(), picked, lots, i.getInspectQty(), i.getResult());
                Map<Slot, BigDecimal> rejected = new LinkedHashMap<>();
                handled = reject(i.getInspectQty(), picked, lots, rejected);
                frozen = hold(i, lots, rejected);
            }
        }
        BigDecimal own = Decimals.sum(frozen, HoldLine::qty);
        i.setUnfrozenQty(i.getInspectQty().subtract(handled).subtract(own));
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getUnfrozenQty, i.getUnfrozenQty())
                .set(MesInspection::getRevokedQty, i.getInspectQty().subtract(own)).eq(MesInspection::getId, i.getId()));
        return own;
    }

    /** 处理单执行处置、录入挑选结果之前：待处置的产品以处理结果为准，其中复检合格的不再放行 */
    void disposing(Long inspectionId, String deliveryNo) {
        Lots lots = new Lots(deliveryNo);
        for (MesOqcLot l : lots.of(x -> inspectionId.equals(x.getNcrInspectionId()) && x.getInspectionId() != null)) {
            addRevoked(l.getInspectionId(), l.getQty());
            lots.move(l, l.getQty(), null, inspectionId);
        }
    }

    /**
     * 处理单放行了冻结的库存
     *
     * @param released 放行的库存位置和数量
     * @param pass     让步接收、挑选合格的可以出库；报废、返工的移出台账
     */
    void disposed(Long inspectionId, String deliveryNo, List<HoldLine> released, boolean pass) {
        Lots lots = new Lots(deliveryNo);
        for (HoldLine line : released) {
            List<MesOqcLot> rows = lots.of(x -> Slot.of(x).stock().equals(Slot.of(line)) && inspectionId.equals(x.getNcrInspectionId()));
            boolean whole = line.qty().compareTo(Decimals.sum(rows, MesOqcLot::getQty)) == 0;
            BigDecimal left = line.qty();
            for (MesOqcLot l : rows) {
                if (!l.getSerialNo().isEmpty() && !whole) {
                    // 不能确定处置的是哪几件，都须重新检验
                    lots.remove(l, l.getQty());
                    continue;
                }
                BigDecimal part = left.min(l.getQty());
                lots.move(l, part, pass ? inspectionId : null, null);
                left = left.subtract(part);
            }
        }
    }

    /** 处理单取消（误判）：复检合格的继续有效，其余的重新检验 */
    void cancelled(Long inspectionId, String deliveryNo) {
        Lots lots = new Lots(deliveryNo);
        lots.of(x -> inspectionId.equals(x.getNcrInspectionId())).forEach(l -> lots.move(l, l.getQty(), l.getInspectionId(), null));
    }

    // ---------------------------------------------------------------- 内部

    /** 检验合格：各库位先对应还没有检验的，再对应待处置的 */
    private void pass(MesInspection i, Map<Slot, BigDecimal> picked, Lots lots) {
        BigDecimal left = i.getInspectQty();
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            BigDecimal part = left.min(e.getValue().subtract(lots.total(e.getKey())).max(BigDecimal.ZERO));
            lots.add(e.getKey(), i.getId(), null, part);
            left = left.subtract(part);
        }
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            BigDecimal room = left.min(e.getValue().subtract(lots.passed(e.getKey())).max(BigDecimal.ZERO));
            for (MesOqcLot l : lots.of(x -> Slot.of(x).equals(e.getKey()) && x.getInspectionId() == null)) {
                BigDecimal part = room.min(l.getQty());
                lots.move(l, part, i.getId(), l.getNcrInspectionId());
                room = room.subtract(part);
                left = left.subtract(part);
            }
        }
    }

    /**
     * 检验不合格
     *
     * @param rejected 各库位需要新冻结的数量
     * @return 由原处理单继续处置的数量
     */
    private BigDecimal reject(BigDecimal qty, Map<Slot, BigDecimal> picked, Lots lots, Map<Slot, BigDecimal> rejected) {
        BigDecimal left = qty;
        // 减少拣货后放行的可能多于现在拣出的：多出的产品已经不在拣货中，不能用来抵消现在判为不合格的
        picked.forEach((slot, n) -> revoke(lots, slot, lots.passed(slot).subtract(n)));
        for (Map.Entry<Slot, BigDecimal> e : picked.entrySet()) {
            BigDecimal part = left.min(e.getValue().subtract(lots.total(e.getKey())).max(BigDecimal.ZERO));
            rejected.merge(e.getKey(), part, BigDecimal::add);
            left = left.subtract(part);
        }
        BigDecimal handled = BigDecimal.ZERO;
        // 依次：复检合格、仍由原处理单冻结的，其他合格的，让步接收、挑选合格的
        for (Slot slot : picked.keySet()) {
            BigDecimal part = revokeRechecked(lots, slot, left);
            handled = handled.add(part);
            left = left.subtract(part);
        }
        for (Slot slot : picked.keySet()) {
            BigDecimal part = revokePassed(lots, slot, left);
            rejected.merge(slot, part, BigDecimal::add);
            left = left.subtract(part);
        }
        // 剩余的只能是仍待处置的
        return handled.add(left);
    }

    /** 冻结不合格的库存（冻结记录按库存位置，不区分序列号），记入台账；返回实际冻结的 */
    private List<HoldLine> hold(MesInspection i, Lots lots, Map<Slot, BigDecimal> rejected) {
        Map<Slot, BigDecimal> stocks = new LinkedHashMap<>();
        rejected.forEach((slot, qty) -> stocks.merge(slot.stock(), qty, BigDecimal::add));
        List<HoldLine> frozen = holdService.holdRejected(i.getSourceNo(), i.getInspNo(),
                stocks.entrySet().stream().map(e -> e.getKey().line(e.getValue())).toList());
        Map<Slot, BigDecimal> left = new HashMap<>();
        frozen.forEach(l -> left.put(Slot.of(l), l.qty()));
        rejected.forEach((slot, qty) -> {
            BigDecimal part = qty.min(left.getOrDefault(slot.stock(), BigDecimal.ZERO));
            lots.add(slot, null, i.getId(), part);
            left.merge(slot.stock(), part.negate(), BigDecimal::add);
        });
        return frozen;
    }

    /** 撤回某库位放行的数量 */
    private void revoke(Lots lots, Slot slot, BigDecimal qty) {
        if (qty.signum() > 0) {
            revokePassed(lots, slot, qty.subtract(revokeRechecked(lots, slot, qty)));
        }
    }

    /** 撤回复检合格的，回到原处理单；返回撤回的数量 */
    private BigDecimal revokeRechecked(Lots lots, Slot slot, BigDecimal qty) {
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
    private BigDecimal revokePassed(Lots lots, Slot slot, BigDecimal qty) {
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
    private void check(String deliveryNo, Map<Slot, BigDecimal> picked, Lots lots, BigDecimal qty, QcResult result) {
        BigDecimal total = Decimals.sum(picked.values(), v -> v);
        if (total.signum() == 0) {
            throw new BizException("mes.error.deliveryNotPicked", deliveryNo);
        }
        if (qty.compareTo(total) > 0) {
            throw new BizException("mes.error.lotQuantityExceedsPicked", plain(total));
        }
        BigDecimal passed = Decimals.sum(passed(picked, lots).values(), v -> v);
        if (result != null && result != QcResult.FAIL && passed.add(qty).compareTo(total) > 0) {
            throw new BizException("mes.error.oqcPassExceedsPicked", plain(total), plain(passed));
        }
        if (picked.keySet().stream().anyMatch(s -> !s.serialNo().isEmpty())) {
            // 序列号管理：数量须能确定是哪几件
            BigDecimal fresh = Decimals.sum(picked.keySet().stream().filter(s -> lots.total(s).signum() == 0).toList(), picked::get);
            BigDecimal whole = result == QcResult.FAIL ? total : total.subtract(passed);
            if (qty.compareTo(whole) != 0 && qty.compareTo(fresh) != 0) {
                throw new BizException("mes.error.oqcSerialPartial", plain(whole), plain(fresh));
            }
        }
    }

    private static Map<Key, BigDecimal> passed(Map<Slot, BigDecimal> picked, Lots lots) {
        Map<Key, BigDecimal> map = new HashMap<>();
        picked.forEach((slot, qty) -> map.merge(slot.key(), qty.min(lots.passed(slot)), BigDecimal::add));
        return map;
    }

    /** 检验单录入时的拣货库位、序列号；没有记录的（以前的检验单）为该批次的全部库位 */
    private static Predicate<Slot> inspected(MesInspection i) {
        if (!StringUtils.hasText(i.getPickSnapshot())) {
            return s -> true;
        }
        Set<Long> ids = Arrays.stream(i.getPickSnapshot().split("\n", 2)[0].split(",")).filter(StringUtils::hasText).map(x -> Long.valueOf(x.substring(0, x.indexOf(':')))).collect(Collectors.toSet());
        Set<String> serials = serials(i.getPickSnapshot());
        return s -> ids.contains(s.locationId()) && (s.serialNo().isEmpty() || serials.contains(s.serialNo()));
    }

    /** 拣货快照中的序列号 */
    private static Set<String> serials(String snapshot) {
        String[] lines = snapshot == null ? new String[0] : snapshot.split("\n");
        return Arrays.stream(lines).skip(1).collect(Collectors.toSet());
    }

    /** 发货通知现在的拣货：各库存位置的数量，序列号管理的每件一个位置 */
    private class Pick {

        private final Map<Slot, BigDecimal> slots = new LinkedHashMap<>();

        Pick(String deliveryNo) {
            scmQueryService.pickedLines(deliveryNo).forEach(l -> {
                Slot slot = Slot.of(l.stock());
                if (l.serials().isEmpty()) {
                    slots.merge(slot, l.stock().qty(), BigDecimal::add);
                } else {
                    l.serials().forEach(no -> slots.put(slot.serial(no), BigDecimal.ONE));
                }
            });
        }

        Map<Slot, BigDecimal> of(Key key) {
            Map<Slot, BigDecimal> map = new LinkedHashMap<>(slots);
            map.keySet().removeIf(s -> !s.key().equals(key));
            return map;
        }

        /** 第一行为各库位的数量（库位:数量，逗号分隔），之后每行一个序列号 */
        String snapshot(Key key) {
            Map<Long, BigDecimal> locations = new TreeMap<>();
            Set<String> lines = new TreeSet<>();
            of(key).forEach((slot, qty) -> {
                locations.merge(slot.locationId(), qty, BigDecimal::add);
                if (!slot.serialNo().isEmpty()) {
                    lines.add("\n" + slot.serialNo());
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

    /** 一张发货通知的台账，修改同时写入数据库 */
    private class Lots {

        private final String deliveryNo;
        private final List<MesOqcLot> rows;

        Lots(String deliveryNo) {
            this.deliveryNo = deliveryNo;
            this.rows = new ArrayList<>(lotMapper.selectByDelivery(deliveryNo));
        }

        /** 符合条件的行，新的在前 */
        List<MesOqcLot> of(Predicate<MesOqcLot> filter) {
            List<MesOqcLot> list = new ArrayList<>(rows.stream().filter(filter).toList());
            Collections.reverse(list);
            return list;
        }

        Set<Slot> slots() {
            return rows.stream().map(Slot::of).collect(Collectors.toSet());
        }

        BigDecimal total(Slot slot) {
            return Decimals.sum(of(l -> Slot.of(l).equals(slot)), MesOqcLot::getQty);
        }

        BigDecimal passed(Slot slot) {
            return Decimals.sum(of(l -> Slot.of(l).equals(slot) && l.getInspectionId() != null), MesOqcLot::getQty);
        }

        void add(Slot slot, Long inspectionId, Long ncrInspectionId, BigDecimal qty) {
            if (qty.signum() <= 0) {
                return;
            }
            for (MesOqcLot l : rows) {
                if (Slot.of(l).equals(slot) && Objects.equals(l.getInspectionId(), inspectionId) && Objects.equals(l.getNcrInspectionId(), ncrInspectionId)) {
                    setQty(l, l.getQty().add(qty));
                    return;
                }
            }
            MesOqcLot l = new MesOqcLot();
            l.setDeliveryNo(deliveryNo);
            l.setWarehouseId(slot.warehouseId());
            l.setLocationId(slot.locationId());
            l.setMaterialId(slot.key().materialId());
            l.setBatchNo(slot.key().batchNo());
            l.setSerialNo(slot.serialNo());
            l.setInspectionId(inspectionId);
            l.setNcrInspectionId(ncrInspectionId);
            l.setQty(qty);
            lotMapper.insert(l);
            rows.add(l);
        }

        void remove(MesOqcLot l, BigDecimal qty) {
            if (qty.signum() <= 0) {
                return;
            }
            if (qty.compareTo(l.getQty()) == 0) {
                lotMapper.deleteById(l.getId());
                rows.remove(l);
            } else {
                setQty(l, l.getQty().subtract(qty));
            }
        }

        /** 改为由其他检验单放行、处置；两者都为空时成为还没有检验的 */
        void move(MesOqcLot l, BigDecimal qty, Long inspectionId, Long ncrInspectionId) {
            Slot slot = Slot.of(l);
            remove(l, qty);
            if (inspectionId != null || ncrInspectionId != null) {
                add(slot, inspectionId, ncrInspectionId, qty);
            }
        }

        private void setQty(MesOqcLot l, BigDecimal qty) {
            l.setQty(qty);
            lotMapper.update(Wrappers.<MesOqcLot>lambdaUpdate().set(MesOqcLot::getQty, qty).eq(MesOqcLot::getId, l.getId()));
        }
    }
}
