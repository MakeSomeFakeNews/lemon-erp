package com.lemon.erp.modules.mes.service;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Comparator;
import java.util.Collection;
import java.time.LocalDateTime;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.entity.MesReport;
import com.lemon.erp.modules.mes.entity.MesReportInspection;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesReportInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 成品检验与末道工序报工的数量对应（{@link MesReportInspection}），以及由此得出的可完工入库数量。
 * <ul>
 *     <li>可完工入库的数量只来自实际对应的报工：每件产品只由当前有效的一张检验单决定，重复检验不会增加可入库数量</li>
 *     <li>报工：先对应报工之前已经送检、还没有对应报工的检验单，其余进入待检任务</li>
 *     <li>手工新建、修改检验单：依次对应待检任务中的、还没有检验的、判为不合格且没有放行的（返工后重新检验）、
 *         已经合格还没有入库的（复检，以新的检验单为准）报工数量；仍有多余的记为没有对应产品（报工为空），不能放行。
 *         改小数量、改为其他工单、删除草稿时，数量退回原检验单或原工单的待检任务</li>
 *     <li>撤销报工：只影响这次报工实际对应的数量，待检的减少，已经开始检验的记为撤销数量，不合格品处理单同步减少</li>
 *     <li>不使用报工的工单没有数量对应，按检验单的数量放行</li>
 * </ul>
 * 各方法先锁定工单，须在事务中调用
 */
@Service
@RequiredArgsConstructor
class FqcCoverageService {

    private final MesReportInspectionMapper linkMapper;
    private final MesInspectionMapper inspectionMapper;
    private final MesWorkOrderMapper workOrderMapper;
    private final MesMaterialService materialPlanService;
    private final InspectionTasks tasks;
    private final FqcNcrSync ncrSync;

    /** 成品检验单所属的工单，其他检验单为空 */
    static Long woOf(MesInspection i) {
        return i.getType() == QcType.FQC ? i.getWoId() : null;
    }

    /** 按 ID 顺序锁定工单：检验单的新建、修改、删除、确认与报工、撤销、完工入库依次处理 */
    void lock(Collection<Long> woIds) {
        woIds.stream().distinct().sorted().forEach(workOrderMapper::lock);
    }

    /** 可完工入库的数量合计 */
    BigDecimal releasable(Long woId) {
        lock(List.of(woId));
        normalize(woId, null);
        return load(woId).released();
    }

    /** 末道工序报工（报工记录已保存） */
    void onReport(MesWorkOrder wo, Long reportId, BigDecimal qty) {
        if (!required(wo.getMaterialId())) {
            return;
        }
        lock(List.of(wo.getId()));
        normalize(wo.getId(), null);
        BigDecimal left = qty.subtract(sum(load(wo.getId()).links().stream().filter(l -> reportId.equals(l.getReportId())).toList()));
        if (left.signum() > 0) {
            link(wo.getId(), reportId, addPending(wo, left), null, left);
        }
    }

    /** 新建检验单（草稿） */
    void onCreated(MesInspection i) {
        lock(List.of(i.getWoId()));
        cover(i.getWoId(), i.getId());
    }

    /**
     * 修改检验单、录入待检任务的结果之后
     *
     * @param old 修改前
     * @param now 修改后
     */
    void onUpdated(MesInspection old, MesInspection now) {
        Long from = woOf(old);
        Long to = woOf(now);
        if (from != null) {
            normalize(from, now.getId());
        }
        if (from != null && !from.equals(to)) {
            // 不再检验原工单：对应的数量退回
            List<MesReportInspection> units = remove(load(from).of(now.getId()));
            setRevoked(now.getId(), BigDecimal.ZERO);
            giveBack(from, units, old.getStatus() == InspectionStatus.PENDING ? old.getInspectQty().subtract(sum(units)) : BigDecimal.ZERO);
        } else if (from != null) {
            BigDecimal drop = old.getInspectQty().subtract(now.getInspectQty());
            BigDecimal revoked = Decimals.nz(old.getRevokedQty());
            if (drop.signum() > 0 && revoked.signum() > 0) {
                // 改小的数量先抵已撤销的
                revoked = revoked.subtract(drop).max(BigDecimal.ZERO);
                setRevoked(now.getId(), revoked);
            }
            // 先去掉没有对应产品的，再退回最近的报工
            List<MesReportInspection> links = load(from).of(now.getId());
            List<MesReportInspection> order = new ArrayList<>(links.stream().filter(l -> l.getReportId() == null).toList());
            order.addAll(reversed(links.stream().filter(l -> l.getReportId() != null).toList()));
            List<MesReportInspection> units = take(order, sum(links).subtract(now.getInspectQty().subtract(revoked)));
            giveBack(from, units, old.getStatus() == InspectionStatus.PENDING ? drop.subtract(sum(units)) : BigDecimal.ZERO);
        }
        if (to != null) {
            cover(to, now.getId());
        }
    }

    /** 删除检验单之后：删除草稿的，数量退回；删除待检任务的，不再自动生成 */
    void onDeleted(MesInspection old) {
        Long woId = woOf(old);
        if (woId != null) {
            List<MesReportInspection> units = remove(load(woId).of(old.getId()));
            if (old.getStatus() == InspectionStatus.DRAFT) {
                giveBack(woId, units, BigDecimal.ZERO);
            }
        }
    }

    /** 检验单确认之后：由它重新检验的数量，不再按原来的不合格品处理单处置 */
    void onConfirmed(MesInspection i) {
        Map<Long, BigDecimal> bySource = new LinkedHashMap<>();
        load(i.getWoId()).of(i.getId()).stream().filter(l -> l.getSourceInspectionId() != null)
                .forEach(l -> bySource.merge(l.getSourceInspectionId(), l.getQty(), BigDecimal::add));
        bySource.forEach(ncrSync::onReinspected);
    }

    /** 工单完工、关闭后删除待检任务之前 */
    void unlinkPending(Long woId) {
        State s = load(woId);
        s.inspections().stream().filter(i -> i.getStatus() == InspectionStatus.PENDING).forEach(i -> remove(s.of(i.getId())));
    }

    /** 撤销末道工序的报工之前（报工记录还在）：补齐以前没有记录的对应关系 */
    void beforeRevoke(Long woId) {
        lock(List.of(woId));
        normalize(woId, null);
    }

    /** 撤销末道工序的报工（报工记录已删除） */
    void onReportRevoked(Long woId, MesReport report) {
        for (MesReportInspection l : load(woId).links().stream().filter(x -> report.getId().equals(x.getReportId())).toList()) {
            linkMapper.deleteById(l.getId());
            MesInspection i = load(woId).find(l.getInspectionId());
            supersede(l, i == null || i.getStatus() != InspectionStatus.CONFIRMED);
            if (i == null) {
                continue;
            }
            if (i.getStatus() == InspectionStatus.PENDING) {
                tasks.changeQty(i, i.getInspectQty().subtract(l.getQty()));
                continue;
            }
            if (i.getStatus() == InspectionStatus.CONFIRMED && i.getResult() == QcResult.FAIL) {
                ncrSync.onRevoked(i, l.getQty());
            }
            addRevoked(i, l.getQty());
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 工单的检验单、数量对应、末道工序的报工 */
    private record State(List<MesInspection> inspections, List<MesReportInspection> links, List<MesReport> reports) {

        MesInspection find(Long id) {
            return inspections.stream().filter(i -> i.getId().equals(id)).findFirst().orElse(null);
        }

        List<MesReportInspection> of(Long inspectionId) {
            return links.stream().filter(l -> l.getInspectionId().equals(inspectionId)).toList();
        }

        /** 对应了报工的数量 */
        BigDecimal real(MesInspection i) {
            return sum(of(i.getId()).stream().filter(l -> l.getReportId() != null).toList());
        }

        /** 送检数量中还没有对应关系的：先送检后报工，或启用数量对应之前的检验单 */
        BigDecimal free(MesInspection i) {
            BigDecimal moved = sum(links.stream().filter(l -> i.getId().equals(l.getSourceInspectionId())).toList());
            return i.getInspectQty().subtract(Decimals.nz(i.getRevokedQty())).subtract(moved).subtract(sum(of(i.getId()))).max(BigDecimal.ZERO);
        }

        /** 报工中还没有送检的数量 */
        BigDecimal uncovered(MesReport r) {
            return r.getGoodQty().subtract(sum(links.stream().filter(l -> r.getId().equals(l.getReportId())).toList())).max(BigDecimal.ZERO);
        }

        /** 检验单放行的数量 */
        BigDecimal released(MesInspection i) {
            return i.getPassedQty().min(reports.isEmpty() ? free(i) : real(i));
        }

        BigDecimal released() {
            return Decimals.sum(inspections, this::released);
        }
    }

    private State load(Long woId) {
        return new State(linkMapper.selectFqc(woId), linkMapper.selectByWo(woId), linkMapper.selectLastOpReports(woId));
    }

    /**
     * 有报工时，把还没有对应关系的送检数量对应到还没有送检的报工：先送检后报工的，以及启用数量对应之前的检验单、报工。
     * 按先后对应；送检的比报工多（有重复检验）时，不合格、待检的优先，避免多放行。
     * 第一次报工之后送检、仍然多出来的，记为没有对应产品，不能用于以后的报工
     */
    private void normalize(Long woId, Long excludeId) {
        State s = load(woId);
        if (s.reports().isEmpty()) {
            return;
        }
        List<MesInspection> list = new ArrayList<>(s.inspections().stream()
                .filter(i -> !i.getId().equals(excludeId) && s.free(i).signum() > 0).toList());
        if (list.isEmpty()) {
            return;
        }
        if (Decimals.sum(list, s::free).compareTo(Decimals.sum(s.reports(), s::uncovered)) > 0) {
            list.sort(Comparator.comparing(i -> i.getPassedQty().signum() > 0));
        }
        LocalDateTime firstReport = s.reports().get(0).getCreateTime();
        for (MesInspection i : list) {
            BigDecimal left = s.free(i).subtract(coverReports(woId, i.getId(), s.free(i)));
            boolean before = i.getCreateTime() != null && firstReport != null && !i.getCreateTime().isAfter(firstReport);
            if (left.signum() > 0 && i.getStatus() != InspectionStatus.PENDING && !before) {
                link(woId, null, i.getId(), null, left);
            }
        }
    }

    /** 对应还没有送检的报工，按报工先后，返回对应的数量 */
    private BigDecimal coverReports(Long woId, Long inspectionId, BigDecimal qty) {
        State s = load(woId);
        BigDecimal left = qty;
        for (MesReport r : s.reports()) {
            BigDecimal part = left.min(s.uncovered(r));
            if (part.signum() > 0) {
                link(woId, r.getId(), inspectionId, null, part);
                left = left.subtract(part);
            }
        }
        return qty.subtract(left);
    }

    /** 检验单还没有对应的数量，依次取：待检任务的、还没有送检的、判为不合格且没有放行的、已经合格还没有入库的 */
    private void cover(Long woId, Long inspectionId) {
        normalize(woId, inspectionId);
        State s = load(woId);
        BigDecimal need = s.free(s.find(inspectionId));
        if (need.signum() <= 0 || s.reports().isEmpty()) {
            return;
        }
        MesInspection pending = pending(s.inspections());
        if (pending != null) {
            List<MesReportInspection> units = take(s.of(pending.getId()), need);
            units.forEach(u -> link(woId, u.getReportId(), inspectionId, null, u.getQty()));
            tasks.changeQty(pending, pending.getInspectQty().subtract(sum(units)));
            need = need.subtract(sum(units));
        }
        need = need.subtract(coverReports(woId, inspectionId, need));
        for (MesInspection f : s.inspections()) {
            if (confirmed(f, inspectionId) && f.getResult() == QcResult.FAIL) {
                State now = load(woId);
                need = need.subtract(reinspect(woId, inspectionId, f, now, need.min(now.real(f).subtract(now.released(f)))));
            }
        }
        // 复检：已经入库的不再占用
        BigDecimal spare = load(woId).released().subtract(workOrderMapper.selectById(woId).getFinishedQty());
        for (MesInspection f : reversed(s.inspections())) {
            if (confirmed(f, inspectionId)) {
                State now = load(woId);
                BigDecimal moved = reinspect(woId, inspectionId, f, now, need.min(spare).min(now.released(f)));
                need = need.subtract(moved);
                spare = spare.subtract(moved);
            }
        }
        if (need.signum() > 0) {
            link(woId, null, inspectionId, null, need);
        }
    }

    private static boolean confirmed(MesInspection f, Long exceptId) {
        return !f.getId().equals(exceptId) && f.getStatus() == InspectionStatus.CONFIRMED;
    }

    /** 原检验单 f 的一部分产品改由另一张检验单检验，返回数量 */
    private BigDecimal reinspect(Long woId, Long inspectionId, MesInspection f, State now, BigDecimal qty) {
        List<MesReportInspection> own = reversed(now.of(f.getId()).stream().filter(l -> l.getReportId() != null).toList());
        List<MesReportInspection> units = take(own, qty);
        for (MesReportInspection u : units) {
            supersede(u, false);
            link(woId, u.getReportId(), inspectionId, f.getId(), u.getQty());
        }
        return sum(units);
    }

    /** 不再由某张检验单检验的数量：重新检验的退回原检验单，其余退回待检任务 */
    private void giveBack(Long woId, List<MesReportInspection> units, BigDecimal unlinked) {
        units.stream().filter(u -> u.getSourceInspectionId() != null)
                .forEach(u -> link(woId, u.getReportId(), u.getSourceInspectionId(), null, u.getQty()));
        List<MesReportInspection> own = units.stream().filter(u -> u.getSourceInspectionId() == null && u.getReportId() != null).toList();
        BigDecimal total = sum(own).add(unlinked.max(BigDecimal.ZERO));
        MesWorkOrder wo = total.signum() > 0 ? workOrderMapper.selectById(woId) : null;
        if (wo == null || !wo.getStatus().isExecutable() || !required(wo.getMaterialId())) {
            return;
        }
        Long pendingId = addPending(wo, total);
        own.forEach(u -> link(woId, u.getReportId(), pendingId, null, u.getQty()));
    }

    /** 增加工单的待检数量，同一工单合并为一张待检任务 */
    private Long addPending(MesWorkOrder wo, BigDecimal qty) {
        MesInspection pending = pending(linkMapper.selectFqc(wo.getId()));
        if (pending != null) {
            tasks.changeQty(pending, pending.getInspectQty().add(qty));
            return pending.getId();
        }
        MesInspection task = tasks.newTask(QcType.FQC, wo.getWoNo(), wo.getMaterialId(), qty);
        task.setWoId(wo.getId());
        inspectionMapper.insert(task);
        return task.getId();
    }

    /** 重新检验的数量再次变动时，原检验单不再恢复这部分数量；新检验单还没有确认就撤销报工的，原处理单同步减少 */
    private void supersede(MesReportInspection link, boolean revoked) {
        MesInspection source = link.getSourceInspectionId() == null ? null : inspectionMapper.selectById(link.getSourceInspectionId());
        if (source != null) {
            if (revoked) {
                ncrSync.onRevoked(source, link.getQty());
            }
            addRevoked(source, link.getQty());
        }
    }

    private void link(Long woId, Long reportId, Long inspectionId, Long sourceId, BigDecimal qty) {
        for (MesReportInspection l : linkMapper.selectByWo(woId)) {
            if (Objects.equals(l.getReportId(), reportId) && l.getInspectionId().equals(inspectionId) && Objects.equals(l.getSourceInspectionId(), sourceId)) {
                setQty(l, l.getQty().add(qty));
                return;
            }
        }
        MesReportInspection l = new MesReportInspection();
        l.setWoId(woId);
        l.setReportId(reportId);
        l.setInspectionId(inspectionId);
        l.setSourceInspectionId(sourceId);
        l.setQty(qty);
        linkMapper.insert(l);
    }

    /** 从 links 中按顺序取出 qty（不足时全部取出），返回取出的部分 */
    private List<MesReportInspection> take(List<MesReportInspection> links, BigDecimal qty) {
        List<MesReportInspection> taken = new ArrayList<>();
        BigDecimal left = qty;
        for (MesReportInspection l : links) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal part = left.min(l.getQty());
            left = left.subtract(part);
            MesReportInspection t = new MesReportInspection();
            t.setReportId(l.getReportId());
            t.setSourceInspectionId(l.getSourceInspectionId());
            t.setQty(part);
            taken.add(t);
            if (part.compareTo(l.getQty()) == 0) {
                linkMapper.deleteById(l.getId());
            } else {
                setQty(l, l.getQty().subtract(part));
            }
        }
        return taken;
    }

    private List<MesReportInspection> remove(List<MesReportInspection> links) {
        return take(links, sum(links));
    }

    private void setQty(MesReportInspection l, BigDecimal qty) {
        linkMapper.update(Wrappers.<MesReportInspection>lambdaUpdate().set(MesReportInspection::getQty, qty).eq(MesReportInspection::getId, l.getId()));
    }

    private void addRevoked(MesInspection i, BigDecimal qty) {
        if (qty.signum() > 0) {
            setRevoked(i.getId(), Decimals.nz(i.getRevokedQty()).add(qty).min(i.getInspectQty()));
        }
    }

    private void setRevoked(Long inspectionId, BigDecimal qty) {
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().set(MesInspection::getRevokedQty, qty).eq(MesInspection::getId, inspectionId));
    }

    private boolean required(Long materialId) {
        MesMaterialPlan plan = materialPlanService.plans(Set.of(materialId)).get(materialId);
        return plan != null && Integer.valueOf(1).equals(plan.getFqcRequired());
    }

    private static MesInspection pending(List<MesInspection> list) {
        return list.stream().filter(i -> i.getStatus() == InspectionStatus.PENDING).findFirst().orElse(null);
    }

    private static BigDecimal sum(List<MesReportInspection> links) {
        return Decimals.sum(links, MesReportInspection::getQty);
    }

    private static <T> List<T> reversed(List<T> list) {
        List<T> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }
}
