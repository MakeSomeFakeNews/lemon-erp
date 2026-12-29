package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import com.lemon.erp.modules.mes.mapper.MesOqcLotMapper;
import com.lemon.erp.modules.mes.service.OqcCoverageService.Key;
import com.lemon.erp.modules.wms.model.HoldLine;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** 已锁定的发货通知的实物台账。逐件结论按库存位置和序列号检索，未能逐件区分的冻结按候选集合核算 */
final class OqcLedger {

    /** 库存位置；序列号管理的为其中一件，其他的序列号为空串 */
    record Slot(Long warehouseId, Long locationId, Key key, String serialNo) {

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

        HoldLine line(BigDecimal qty, List<String> serials) {
            return new HoldLine(warehouseId, locationId, key.materialId(), key.batchNo(), qty, serials);
        }
    }

    static String serials(Collection<Slot> slots) {
        return slots.stream().map(Slot::serialNo).sorted().collect(Collectors.joining("\n"));
    }

    /** 本次要补冻的数量，以及数量足额后可以登记的组内逐件判退 */
    record Freeze(Slot slot, BigDecimal qty, String candidates, Set<Slot> rejected) {
    }

    /** 同一组实物可能由多张处理单分别冻结一部分。各单只保留自己负责的数量 */
    private static class SerialGroup {
        final Slot stock;
        final Set<Slot> members;
        final List<MesOqcLot> holds = new ArrayList<>();

        SerialGroup(Slot stock, Set<Slot> members) {
            this.stock = stock;
            this.members = members;
        }

        BigDecimal held() {
            return Decimals.sum(holds, MesOqcLot::getQty);
        }
    }

    private final String deliveryNo;
    private final List<MesOqcLot> rows;
    private final Map<Slot, List<MesOqcLot>> bySlot = new HashMap<>();

    // 读取时建立索引。本次操作按原有冻结计算，操作完成后的任务按新台账重新读取。
    private final Map<Slot, SerialGroup> groupOf = new HashMap<>();
    private final Set<Slot> unidentified = new HashSet<>();

    private final MesOqcLotMapper lotMapper;

    OqcLedger(String deliveryNo, MesOqcLotMapper lotMapper) {
        this(deliveryNo, lotMapper, true);
    }

    OqcLedger(String deliveryNo, MesOqcLotMapper lotMapper, boolean lock) {
        this.lotMapper = lotMapper;
        this.deliveryNo = deliveryNo;
        this.rows = new ArrayList<>(lotMapper.selectByDelivery(deliveryNo, lock));
        for (MesOqcLot l : rows) {
            bySlot.computeIfAbsent(Slot.of(l), k -> new ArrayList<>()).add(l);
            if (l.getNcrInspectionId() == null || !l.getSerialNo().isEmpty()) {
                continue;
            }
            if (l.getCandidateSerials() == null) {
                unidentified.add(Slot.of(l));
                continue;
            }
            Set<Slot> members = candidates(l);
            SerialGroup group = members.stream().map(groupOf::get).filter(Objects::nonNull).findFirst().orElseGet(() -> new SerialGroup(Slot.of(l), members));
            if (!group.members.equals(members)) {
                // 历史快照重叠时无法从数量判定归属
                unidentified.add(Slot.of(l));
            }
            group.holds.add(l);
            members.forEach(member -> groupOf.put(member, group));
        }
    }

    Set<Slot> candidates(MesOqcLot row) {
        Slot slot = Slot.of(row);
        if (!slot.serialNo().isEmpty()) {
            return Set.of(slot);
        }
        if (row.getCandidateSerials() != null) {
            return row.getCandidateSerials().lines().map(slot::serial).collect(Collectors.toSet());
        }
        // 没有任何序列号的旧冻结记录，仅能限定到该库存位置
        return slots().stream().filter(s -> !s.serialNo().isEmpty() && slot.equals(s.stock())).collect(Collectors.toSet());
    }

    /** 序列号冻结的是具体实物，即使同库位还有其他可用库存，也不能发走这件 */
    boolean blocked(Slot slot) {
        return !slot.serialNo().isEmpty() && (groupOf.containsKey(slot) || unidentified.contains(slot.stock())
                || at(slot).stream().anyMatch(l -> l.getNcrInspectionId() != null));
    }

    void checkIdentified(Set<Slot> target) {
        if (target.stream().anyMatch(s -> unidentified.contains(s.stock()))) {
            throw new BizException("mes.error.oqcUnknownHold");
        }
    }

    BigDecimal concluded(Slot slot) {
        SerialGroup group = groupOf.get(slot);
        if (group != null && group.held().compareTo(BigDecimal.valueOf(group.members.size())) == 0) {
            return BigDecimal.ONE;
        }
        return total(slot);
    }

    /** 复检明确覆盖了挑选合格的数量，且其余实物恰好等于原单冻结数，才可逐件结转。整组复检不能确定归属 */
    void resolveRechecked(Set<Slot> checked) {
        for (SerialGroup group : new HashSet<>(groupOf.values())) {
            if (group.holds.size() != 1 || Collections.disjoint(group.members, checked)) {
                continue;
            }
            Set<Slot> remaining = new HashSet<>(group.members);
            remaining.removeAll(checked);
            if (group.held().compareTo(BigDecimal.valueOf(remaining.size())) == 0 && remaining.stream().allMatch(s -> passed(s).signum() == 0)) {
                MesOqcLot hold = group.holds.get(0);
                clearRejections(hold);
                remove(hold, hold.getQty());
                remaining.forEach(s -> add(s, null, hold.getNcrInspectionId(), BigDecimal.ONE));
            }
        }
    }

    /** 逐件撤回放行后，普通实物直接冻结，候选组只冻结超过已有冻结的差额，仍保留整组身份 */
    List<Freeze> plan(Map<Slot, BigDecimal> rejected) {
        List<Freeze> plan = new ArrayList<>();
        Map<SerialGroup, Set<Slot>> groups = new LinkedHashMap<>();
        rejected.forEach((slot, qty) -> {
            if (qty.signum() <= 0) {
                return;
            }
            SerialGroup group = groupOf.get(slot);
            if (group == null) {
                plan.add(new Freeze(slot, qty, null, Set.of()));
            } else {
                groups.computeIfAbsent(group, k -> new HashSet<>()).add(slot);
            }
        });
        groups.forEach((group, units) -> {
            // 前次复检明确判退的实物仍占用冻结额度，与本次判退取并集，不能反复抵扣同一份冻结。
            group.members.stream().filter(s -> at(s).stream().anyMatch(OqcLedger::groupRejection)).forEach(units::add);
            BigDecimal extra = BigDecimal.valueOf(units.size()).subtract(group.held()).max(BigDecimal.ZERO);
            plan.add(new Freeze(group.stock, extra, serials(group.members), units));
        });
        return plan;
    }

    /** 候选组内的逐件判退只记录结论，冻结数量仍只记在处理单的组行中 */
    private static boolean groupRejection(MesOqcLot row) {
        return row.getInspectionId() == null && row.getNcrInspectionId() == null;
    }

    /** 组内处置、取消或转为逐件冻结时，不再沿用原组内的判退结论 */
    void clearRejections(MesOqcLot hold) {
        if (hold.getCandidateSerials() != null) {
            for (Slot member : candidates(hold)) {
                at(member).stream().filter(OqcLedger::groupRejection).findFirst().ifPresent(row -> remove(row, row.getQty()));
            }
        }
    }

    void freeze(Freeze freeze, Long inspectionId, BigDecimal qty) {
        add(freeze.slot(), null, inspectionId, qty, freeze.candidates());
        if (qty.compareTo(freeze.qty()) == 0) {
            for (Slot slot : freeze.rejected()) {
                if (at(slot).isEmpty()) {
                    add(slot, null, null, BigDecimal.ONE);
                }
            }
        }
    }

    void addGroup(Slot stock, Long inspectionId, BigDecimal qty, Set<Slot> members) {
        add(stock, null, inspectionId, qty, serials(members));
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
        return Decimals.sum(at(slot), MesOqcLot::getQty);
    }

    BigDecimal passed(Slot slot) {
        return Decimals.sum(at(slot), l -> l.getInspectionId() == null ? BigDecimal.ZERO : l.getQty());
    }

    private List<MesOqcLot> at(Slot slot) {
        return bySlot.getOrDefault(slot, List.of());
    }

    void add(Slot slot, Long inspectionId, Long ncrInspectionId, BigDecimal qty) {
        add(slot, inspectionId, ncrInspectionId, qty, null);
    }

    private void add(Slot slot, Long inspectionId, Long ncrInspectionId, BigDecimal qty, String candidates) {
        if (qty.signum() <= 0) {
            return;
        }
        for (MesOqcLot l : at(slot)) {
            if (Objects.equals(l.getInspectionId(), inspectionId) && Objects.equals(l.getNcrInspectionId(), ncrInspectionId)
                    && Objects.equals(l.getCandidateSerials(), candidates)) {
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
        l.setCandidateSerials(candidates);
        l.setInspectionId(inspectionId);
        l.setNcrInspectionId(ncrInspectionId);
        l.setQty(qty);
        lotMapper.insert(l);
        rows.add(l);
        bySlot.computeIfAbsent(slot, k -> new ArrayList<>()).add(l);
    }

    void remove(MesOqcLot l, BigDecimal qty) {
        if (qty.signum() <= 0) {
            return;
        }
        if (qty.compareTo(l.getQty()) == 0) {
            lotMapper.deleteById(l.getId());
            rows.remove(l);
            bySlot.get(Slot.of(l)).remove(l);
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
