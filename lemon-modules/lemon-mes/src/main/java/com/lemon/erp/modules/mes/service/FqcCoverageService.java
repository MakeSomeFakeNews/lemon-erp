package com.lemon.erp.modules.mes.service;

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
 *     <li>报工：合格数量进入待检任务</li>
 *     <li>手工新建、修改检验单：依次对应待检任务中的、还没有检验的、判为不合格且没有放行的（返工后重新检验）报工数量；
 *         改小数量、改为其他工单、删除草稿时，数量退回原工单的待检任务</li>
 *     <li>撤销报工：只影响这次报工实际对应的数量，待检的减少，已经开始检验的记为撤销数量</li>
 * </ul>
 * 一张检验单可用于完工入库的数量 = min(判定可以入库的数量, 送检数量 − 撤销的数量 − 返工后改由其他检验单检验的数量)。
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

    /** 成品检验单所属的工单，其他检验单为空 */
    static Long woOf(MesInspection i) {
        return i.getType() == QcType.FQC ? i.getWoId() : null;
    }

    /** 锁定工单：检验单的新建、修改、删除、确认与报工、撤销串行 */
    void lock(Long... woIds) {
        List.of(woIds).stream().distinct().sorted().forEach(linkMapper::lockWorkOrder);
    }

    /** 可完工入库的数量合计 */
    BigDecimal releasable(Long woId) {
        return credits(linkMapper.selectFqc(woId), linkMapper.selectByWo(woId));
    }

    /** 末道工序报工 */
    void onReport(MesWorkOrder wo, Long reportId, BigDecimal qty) {
        if (!required(wo.getMaterialId())) {
            return;
        }
        lock(wo.getId());
        link(wo.getId(), reportId, addPending(wo, qty), null, qty);
    }

    /** 新建检验单（草稿） */
    void onCreated(MesInspection i) {
        lock(i.getWoId());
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
        if (from != null && !from.equals(to)) {
            // 不再检验原工单：对应的数量退回原工单待检
            List<MesReportInspection> units = remove(of(linkMapper.selectByWo(from), now.getId()));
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
            List<MesReportInspection> links = of(linkMapper.selectByWo(from), now.getId());
            List<MesReportInspection> units = take(reversed(links), sum(links).subtract(now.getInspectQty().subtract(revoked)));
            giveBack(from, units, old.getStatus() == InspectionStatus.PENDING ? drop.subtract(sum(units)) : BigDecimal.ZERO);
        }
        if (to != null) {
            cover(to, now.getId());
        }
    }

    /** 删除检验单之后：删除草稿的，数量退回待检；删除待检任务的，不再自动生成 */
    void onDeleted(MesInspection old) {
        Long woId = woOf(old);
        if (woId != null) {
            List<MesReportInspection> units = remove(of(linkMapper.selectByWo(woId), old.getId()));
            if (old.getStatus() == InspectionStatus.DRAFT) {
                giveBack(woId, units, BigDecimal.ZERO);
            }
        }
    }

    /** 工单完工、关闭后删除待检任务之前 */
    void unlinkPending(Long woId) {
        MesInspection pending = pending(linkMapper.selectFqc(woId));
        if (pending != null) {
            remove(of(linkMapper.selectByWo(woId), pending.getId()));
        }
    }

    /**
     * 撤销末道工序的报工。已完工入库的是检验过的产品，可入库数量合计不低于已完工入库的数量
     *
     * @param goodAfter 撤销后末道工序的累计合格数
     */
    void onReportRevoked(MesWorkOrder wo, MesReport report, BigDecimal goodAfter) {
        Long woId = wo.getId();
        BigDecimal left = report.getGoodQty();
        for (MesReportInspection l : linkMapper.selectByWo(woId).stream().filter(x -> x.getReportId().equals(report.getId())).toList()) {
            left = left.subtract(l.getQty());
            linkMapper.deleteById(l.getId());
            supersede(l, l.getQty());
            MesInspection i = find(linkMapper.selectFqc(woId), l.getInspectionId());
            if (i == null) {
                continue;
            }
            if (i.getStatus() == InspectionStatus.PENDING) {
                tasks.changeQty(i, i.getInspectQty().subtract(l.getQty()));
            } else {
                retire(wo, i, l.getQty());
            }
        }
        List<MesInspection> list = linkMapper.selectFqc(woId);
        List<MesReportInspection> links = linkMapper.selectByWo(woId);
        // 没有对应关系的数量（启用本功能之前的报工）：只扣减待检任务中同样没有对应报工的部分
        MesInspection pending = pending(list);
        if (pending != null && left.signum() > 0) {
            BigDecimal cut = left.min(pending.getInspectQty().subtract(sum(of(links, pending.getId()))));
            if (cut.signum() > 0) {
                tasks.changeQty(pending, pending.getInspectQty().subtract(cut));
            }
        }
        // 没有对应报工的合格数量（同上，或重复检验的）：不能超过剩下的报工中没有被判为不合格、待检的数量，从最近的检验单扣除
        BigDecimal blocked = BigDecimal.ZERO;
        for (MesInspection i : list) {
            blocked = blocked.add(sum(of(links, i.getId())).subtract(credit(i, links)).max(BigDecimal.ZERO));
        }
        BigDecimal excess = credits(list, links).subtract(goodAfter.subtract(blocked).max(wo.getFinishedQty())).min(report.getGoodQty());
        for (MesInspection i : reversed(list)) {
            BigDecimal credit = credit(i, links);
            BigDecimal cut = excess.min(credit.subtract(sum(of(links, i.getId()))));
            if (cut.signum() > 0) {
                addRevoked(i, valid(i, links).subtract(credit).add(cut));
                excess = excess.subtract(cut);
            }
        }
    }

    // ---------------------------------------------------------------- 内部

    /** 检验单还没有对应报工的数量，依次取：待检任务的、还没有检验的、判为不合格且没有放行的 */
    private void cover(Long woId, Long inspectionId) {
        List<MesInspection> list = linkMapper.selectFqc(woId);
        List<MesReportInspection> links = linkMapper.selectByWo(woId);
        MesInspection target = find(list, inspectionId);
        BigDecimal need = target.getInspectQty().subtract(Decimals.nz(target.getRevokedQty())).subtract(sum(of(links, inspectionId)));
        if (need.signum() <= 0) {
            return;
        }
        MesInspection pending = pending(list);
        // 待检任务中没有对应报工的数量（启用本功能之前的报工）同样由本检验单替代
        BigDecimal unlinked = BigDecimal.ZERO;
        if (pending != null) {
            List<MesReportInspection> own = of(links, pending.getId());
            unlinked = pending.getInspectQty().subtract(sum(own)).max(BigDecimal.ZERO);
            List<MesReportInspection> units = take(own, need);
            units.forEach(u -> link(woId, u.getReportId(), inspectionId, null, u.getQty()));
            need = need.subtract(sum(units));
            unlinked = unlinked.min(need);
            tasks.changeQty(pending, pending.getInspectQty().subtract(sum(units)).subtract(unlinked));
        }
        List<MesReport> reports = need.signum() > 0 ? linkMapper.selectLastOpReports(woId) : List.of();
        BigDecimal before = need;
        for (MesReport r : reversed(reports)) {
            BigDecimal free = r.getGoodQty().subtract(sum(linkMapper.selectByWo(woId).stream().filter(l -> l.getReportId().equals(r.getId())).toList()));
            BigDecimal qty = need.min(free);
            if (qty.signum() > 0) {
                link(woId, r.getId(), inspectionId, null, qty);
                need = need.subtract(qty);
            }
        }
        need = need.subtract(unlinked.subtract(before.subtract(need)).max(BigDecimal.ZERO));
        for (MesInspection f : list) {
            if (need.signum() <= 0) {
                break;
            }
            if (f.getId().equals(inspectionId) || f.getStatus() != InspectionStatus.CONFIRMED || f.getResult() != QcResult.FAIL) {
                continue;
            }
            List<MesReportInspection> current = linkMapper.selectByWo(woId);
            List<MesReportInspection> own = of(current, f.getId());
            List<MesReportInspection> units = take(own, need.min(sum(own).subtract(credit(f, current))));
            for (MesReportInspection u : units) {
                supersede(u, u.getQty());
                link(woId, u.getReportId(), inspectionId, f.getId(), u.getQty());
            }
            need = need.subtract(sum(units));
        }
    }

    /** 不再由某张检验单检验的数量：返工后重新检验的退回原检验单，其余退回待检任务 */
    private void giveBack(Long woId, List<MesReportInspection> units, BigDecimal unlinked) {
        units.stream().filter(u -> u.getSourceInspectionId() != null)
                .forEach(u -> link(woId, u.getReportId(), u.getSourceInspectionId(), null, u.getQty()));
        List<MesReportInspection> own = units.stream().filter(u -> u.getSourceInspectionId() == null).toList();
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

    /** 作废检验单的数量，可入库数量合计不低于已完工入库的数量 */
    private void retire(MesWorkOrder wo, MesInspection i, BigDecimal qty) {
        List<MesReportInspection> links = linkMapper.selectByWo(wo.getId());
        BigDecimal spare = credits(linkMapper.selectFqc(wo.getId()), links).subtract(wo.getFinishedQty()).max(BigDecimal.ZERO);
        BigDecimal credit = credit(i, links);
        BigDecimal max = valid(i, links).subtract(credit).add(credit.min(spare));
        addRevoked(i, qty.min(max));
    }

    /** 返工后重新检验的数量再次变动时，原检验单不再恢复这部分数量 */
    private void supersede(MesReportInspection link, BigDecimal qty) {
        if (link.getSourceInspectionId() != null) {
            MesInspection source = inspectionMapper.selectById(link.getSourceInspectionId());
            if (source != null) {
                addRevoked(source, qty);
            }
        }
    }

    private void link(Long woId, Long reportId, Long inspectionId, Long sourceId, BigDecimal qty) {
        for (MesReportInspection l : linkMapper.selectByWo(woId)) {
            if (l.getReportId().equals(reportId) && l.getInspectionId().equals(inspectionId) && Objects.equals(l.getSourceInspectionId(), sourceId)) {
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

    private static MesInspection find(List<MesInspection> list, Long id) {
        return list.stream().filter(i -> i.getId().equals(id)).findFirst().orElse(null);
    }

    private static List<MesReportInspection> of(List<MesReportInspection> links, Long inspectionId) {
        return links.stream().filter(l -> l.getInspectionId().equals(inspectionId)).toList();
    }

    private static BigDecimal sum(List<MesReportInspection> links) {
        return Decimals.sum(links, MesReportInspection::getQty);
    }

    /** 检验单仍然有效的送检数量 */
    private static BigDecimal valid(MesInspection i, List<MesReportInspection> links) {
        BigDecimal moved = sum(links.stream().filter(l -> i.getId().equals(l.getSourceInspectionId())).toList());
        return i.getInspectQty().subtract(Decimals.nz(i.getRevokedQty())).subtract(moved).max(BigDecimal.ZERO);
    }

    private static BigDecimal credit(MesInspection i, List<MesReportInspection> links) {
        return i.getPassedQty().min(valid(i, links));
    }

    private static BigDecimal credits(List<MesInspection> list, List<MesReportInspection> links) {
        return Decimals.sum(list, i -> credit(i, links));
    }

    private static <T> List<T> reversed(List<T> list) {
        List<T> copy = new ArrayList<>(list);
        Collections.reverse(copy);
        return copy;
    }
}
