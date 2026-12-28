package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.dto.FqcCredit;
import com.lemon.erp.modules.mes.dto.QmsViews;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.entity.MesReport;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsInspectionDefect;
import com.lemon.erp.modules.mes.entity.QmsInspectionItem;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesReportMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionDefectMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionItemMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.WorkOrderClosedEvent;
import com.lemon.erp.modules.mes.model.WorkOrderCompletedEvent;
import com.lemon.erp.modules.scm.event.TradeDocConfirmedEvent;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.StockHoldService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 检验任务：业务发生时自动生成「待检」的检验单，检验员直接录入结果，不需要手工新建。
 * <ul>
 *     <li>来料：需要来料检验的物料采购入库（冻结待检）后，按物料 + 批次各一张</li>
 *     <li>首件：需要首件检验的工序第一次报工后</li>
 *     <li>出货：设置了「出货需检验」的物料，发货通知确认拣货后按物料 + 批次各一张（{@link MesShipmentInspection}）</li>
 *     <li>成品：设置了「完工需成品检验」的产品，末道工序报工合格后，同一工单还没有开始检验的合并为一张</li>
 * </ul>
 * 手工新建了同一来源的检验单时替代相应的待检任务；工单完工、关闭后删除未检的任务
 */
@Service
@RequiredArgsConstructor
public class MesInspectionTaskService {

    private final MesInspectionMapper inspectionMapper;
    private final MesReportMapper reportMapper;
    private final MesWoOpMapper woOpMapper;
    private final QmsInspectionItemMapper itemMapper;
    private final QmsInspectionDefectMapper defectMapper;
    private final QmsPlanService planService;
    private final MesMaterialService materialPlanService;
    private final StockHoldService holdService;
    private final DocNoService docNoService;

    /** 采购入库确认（同一事务）：该入库单冻结待检的库存生成来料检验任务 */
    @EventListener
    public void onTradeDocConfirmed(TradeDocConfirmedEvent e) {
        if (e.kind() != TradeKind.PURCHASE_IN) {
            return;
        }
        Map<List<Object>, BigDecimal> lots = new LinkedHashMap<>();
        for (WmsStockHold h : holdService.pendingBySource(e.docNo())) {
            lots.merge(List.of(h.getMaterialId(), h.getBatchNo()), h.getQty(), BigDecimal::add);
        }
        lots.forEach((lot, qty) -> {
            MesInspection task = newTask(QcType.IQC, e.docNo(), (Long) lot.get(0), qty);
            task.setBatchNo(StringUtils.hasText((String) lot.get(1)) ? (String) lot.get(1) : null);
            task.setSupplierId(e.partnerId());
            inspectionMapper.insert(task);
        });
    }

    /**
     * 报工后
     *
     * @param op   报工前的工序
     * @param last 是否末道工序
     * @param reportId 报工记录，关联成品检验单
     * @param firstArticle 是否生成首件检验任务（工序委外收回的不生成）
     */
    void onReport(MesWorkOrder wo, MesWoOp op, Long reportId, boolean last, boolean firstArticle, BigDecimal goodQty, BigDecimal scrapQty) {
        boolean first = op.getGoodQty().add(op.getScrapQty()).signum() == 0 && goodQty.add(scrapQty).signum() > 0;
        if (firstArticle && first && Integer.valueOf(1).equals(op.getFirstArticle()) && !inspectionMapper.exists(
                Wrappers.<MesInspection>lambdaQuery().eq(MesInspection::getWoOpId, op.getId()).eq(MesInspection::getType, QcType.FAI))) {
            MesInspection task = newTask(QcType.FAI, wo.getWoNo(), wo.getMaterialId(), BigDecimal.ONE);
            task.setWoId(wo.getId());
            task.setWoOpId(op.getId());
            inspectionMapper.insert(task);
        }
        if (last && goodQty.signum() > 0 && fqcRequired(wo.getMaterialId())) {
            MesInspection pending = pendingFqc(wo.getId());
            if (pending != null) {
                changeQty(pending, pending.getInspectQty().add(goodQty));
                linkReports(List.of(reportId), pending.getId());
            } else {
                MesInspection task = newTask(QcType.FQC, wo.getWoNo(), wo.getMaterialId(), goodQty);
                task.setWoId(wo.getId());
                inspectionMapper.insert(task);
                linkReports(List.of(reportId), task.getId());
            }
        }
    }

    /**
     * 撤销末道工序的报工：还没有检验的扣减待检任务；已经开始检验的保留检验单，记录撤销的数量，这部分不再用于完工入库。
     * 已完工入库的数量不受影响
     *
     * @param wo        工单
     * @param report    撤销的报工
     * @param goodAfter 撤销后末道工序的累计合格数
     */
    void onReportRevoked(MesWorkOrder wo, MesReport report, BigDecimal goodAfter) {
        BigDecimal left = report.getGoodQty();
        if (left.signum() <= 0) {
            return;
        }
        MesInspection linked = report.getFqcInspectionId() == null ? null : inspectionMapper.selectById(report.getFqcInspectionId());
        if (linked != null && linked.getStatus() != InspectionStatus.PENDING) {
            BigDecimal qty = left.min(linked.getInspectQty().subtract(Decimals.nz(linked.getRevokedQty())).max(BigDecimal.ZERO));
            left = left.subtract(qty);
            revoke(wo, linked.getId(), qty);
        }
        MesInspection pending = left.signum() > 0 ? pendingFqc(wo.getId()) : null;
        if (pending != null) {
            changeQty(pending, pending.getInspectQty().subtract(left));
        }
        // 返工后重新检验、没有关联的检验单：可入库数量合计不超过撤销后的合格数，从最近的检验单扣除
        List<FqcCredit> credits = inspectionMapper.selectFqcCredits(wo.getId());
        BigDecimal floor = goodAfter.max(wo.getFinishedQty());
        BigDecimal excess = Decimals.sum(credits, FqcCredit::credit).subtract(floor).min(report.getGoodQty());
        for (FqcCredit c : credits) {
            BigDecimal take = excess.min(c.credit());
            if (take.signum() > 0) {
                BigDecimal remaining = c.getInspectQty().subtract(c.getRevokedQty());
                inspectionMapper.addRevoked(c.getId(), remaining.subtract(c.credit()).add(take));
                excess = excess.subtract(take);
            }
        }
    }

    /** 检验单对应的报工撤销 qty：可入库数量合计不低于已完工入库的数量（已入库的是检验过的产品） */
    private void revoke(MesWorkOrder wo, Long inspectionId, BigDecimal qty) {
        List<FqcCredit> credits = inspectionMapper.selectFqcCredits(wo.getId());
        BigDecimal used = wo.getFinishedQty().subtract(Decimals.sum(credits.stream().filter(c -> !c.getId().equals(inspectionId)).toList(),
                FqcCredit::credit)).max(BigDecimal.ZERO);
        BigDecimal max = credits.stream().filter(c -> c.getId().equals(inspectionId)).findFirst()
                .map(c -> c.getInspectQty().subtract(c.getRevokedQty()).subtract(used.min(c.credit()))).orElse(qty);
        BigDecimal take = qty.min(max);
        if (take.signum() > 0) {
            inspectionMapper.addRevoked(inspectionId, take);
        }
    }

    /** 手工新建检验单后：替代同一来源的待检任务（来料按物料和批次，首件按工序，成品扣减数量） */
    void replacedBy(MesInspection i) {
        if (i.getType() == QcType.FQC && i.getWoId() != null) {
            MesInspection pending = pendingFqc(i.getWoId());
            if (pending != null) {
                changeQty(pending, pending.getInspectQty().subtract(i.getInspectQty()));
            }
            relink(i, pending);
        } else if (i.getType() == QcType.OQC && i.getSourceNo() != null) {
            inspectionMapper.selectList(Wrappers.<MesInspection>lambdaQuery()
                            .eq(MesInspection::getStatus, InspectionStatus.PENDING).eq(MesInspection::getType, QcType.OQC)
                            .eq(MesInspection::getSourceNo, i.getSourceNo()).eq(MesInspection::getMaterialId, i.getMaterialId())
                            .eq(i.getBatchNo() != null, MesInspection::getBatchNo, i.getBatchNo()))
                    .stream().findFirst().ifPresent(p -> changeQty(p, p.getInspectQty().subtract(i.getInspectQty())));
        } else if (i.getType() == QcType.IQC && i.getSourceNo() != null || i.getType() == QcType.FAI) {
            inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                    .eq(MesInspection::getStatus, InspectionStatus.PENDING)
                    .eq(MesInspection::getType, i.getType())
                    .eq(MesInspection::getSourceNo, i.getSourceNo())
                    .eq(MesInspection::getMaterialId, i.getMaterialId())
                    .eq(i.getType() == QcType.FAI, MesInspection::getWoOpId, i.getWoOpId())
                    .eq(i.getBatchNo() != null, MesInspection::getBatchNo, i.getBatchNo()));
        }
    }

    @EventListener
    public void onWorkOrderClosed(WorkOrderClosedEvent e) {
        deletePending(e.woId());
    }

    @EventListener
    public void onWorkOrderCompleted(WorkOrderCompletedEvent e) {
        deletePending(e.woId());
    }

    /** 出货检验任务，来源为发货通知 */
    void createForDelivery(String deliveryNo, Long materialId, String batchNo, BigDecimal qty) {
        MesInspection task = newTask(QcType.OQC, deliveryNo, materialId, qty);
        task.setBatchNo(batchNo);
        inspectionMapper.insert(task);
    }

    /** 工序委外收回检验：过程检验任务，检验结果由 {@link MesInspectionService} 确认时处理委外的待检数量 */
    Long createForOutsource(MesWorkOrder wo, Long opId, Long supplierId, BigDecimal qty, Long logId, String orderNo) {
        MesInspection task = newTask(QcType.IPQC, wo.getWoNo(), wo.getMaterialId(), qty);
        task.setWoId(wo.getId());
        task.setWoOpId(opId);
        task.setSupplierId(supplierId);
        task.setOutsourceLogId(logId);
        task.setRemark("工序委外收回 " + orderNo); // i18n-ignore
        inspectionMapper.insert(task);
        return task.getId();
    }

    /** 撤销工序委外收回：删除还没有确认的检验单 */
    void deleteForOutsource(Long inspectionId) {
        MesInspection i = inspectionMapper.selectById(inspectionId);
        if (i == null) {
            return;
        }
        if (i.getStatus() == InspectionStatus.CONFIRMED) {
            throw new BizException("mes.error.opOutsourceInspected", i.getInspNo());
        }
        inspectionMapper.deleteById(inspectionId);
        itemMapper.delete(Wrappers.<QmsInspectionItem>lambdaQuery().eq(QmsInspectionItem::getInspectionId, inspectionId));
        defectMapper.delete(Wrappers.<QmsInspectionDefect>lambdaQuery().eq(QmsInspectionDefect::getInspectionId, inspectionId));
    }

    // ---------------------------------------------------------------- 内部

    private void linkReports(List<Long> reportIds, Long inspectionId) {
        if (!reportIds.isEmpty()) {
            reportMapper.update(Wrappers.<MesReport>lambdaUpdate().set(MesReport::getFqcInspectionId, inspectionId).in(MesReport::getId, reportIds));
        }
    }

    /**
     * 手工新建的成品检验单对应哪些报工：依次为待检任务的、还没有检验的、检验不合格的（返工后重新检验），按报工先后取满送检数量。
     * 已检验合格的不改变
     */
    private void relink(MesInspection i, MesInspection pending) {
        MesWoOp last = woOpMapper.selectByWo(i.getWoId()).stream().max(Comparator.comparing(MesWoOp::getSeq)).orElse(null);
        if (last == null) {
            return;
        }
        List<MesReport> reports = reportMapper.selectList(Wrappers.<MesReport>lambdaQuery().eq(MesReport::getOpId, last.getId())
                .gt(MesReport::getGoodQty, 0).orderByAsc(MesReport::getId));
        Set<Long> ids = reports.stream().map(MesReport::getFqcInspectionId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, MesInspection> inspections = ids.isEmpty() ? Map.of() : inspectionMapper.selectByIds(ids).stream()
                .collect(Collectors.toMap(MesInspection::getId, Function.identity()));
        Map<Long, Integer> ranks = new HashMap<>();
        for (MesReport r : reports) {
            MesInspection old = r.getFqcInspectionId() == null ? null : inspections.get(r.getFqcInspectionId());
            if (pending != null && pending.getId().equals(r.getFqcInspectionId())) {
                ranks.put(r.getId(), 0);
            } else if (old == null) {
                ranks.put(r.getId(), 1);
            } else if (old.getStatus() == InspectionStatus.CONFIRMED && old.getResult() == QcResult.FAIL) {
                ranks.put(r.getId(), 2);
            }
        }
        BigDecimal left = i.getInspectQty();
        List<Long> linked = new ArrayList<>();
        for (MesReport r : reports.stream().filter(x -> ranks.containsKey(x.getId())).sorted(Comparator.comparing(x -> ranks.get(x.getId()))).toList()) {
            if (left.signum() <= 0) {
                break;
            }
            linked.add(r.getId());
            left = left.subtract(r.getGoodQty());
        }
        linkReports(linked, i.getId());
    }

    private void deletePending(Long woId) {
        inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getWoId, woId).eq(MesInspection::getStatus, InspectionStatus.PENDING));
    }

    private boolean fqcRequired(Long materialId) {
        MesMaterialPlan plan = materialPlanService.plans(Set.of(materialId)).get(materialId);
        return plan != null && Integer.valueOf(1).equals(plan.getFqcRequired());
    }

    private MesInspection pendingFqc(Long woId) {
        return inspectionMapper.selectList(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getWoId, woId).eq(MesInspection::getType, QcType.FQC)
                .eq(MesInspection::getStatus, InspectionStatus.PENDING)).stream().findFirst().orElse(null);
    }

    private MesInspection newTask(QcType type, String sourceNo, Long materialId, BigDecimal qty) {
        MesInspection task = new MesInspection();
        task.setInspNo(docNoService.next(MesInspectionService.DOC_NO));
        task.setType(type);
        task.setSourceNo(sourceNo);
        task.setMaterialId(materialId);
        task.setDefectQty(BigDecimal.ZERO);
        task.setInspectDate(LocalDate.now());
        task.setStatus(InspectionStatus.PENDING);
        sample(task, qty);
        return task;
    }

    /** 改量后重新抽样；减到 0 时删除。只处理仍待检的，已经开始检验的不变 */
    private void changeQty(MesInspection task, BigDecimal qty) {
        if (qty.signum() <= 0) {
            inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                    .eq(MesInspection::getId, task.getId()).eq(MesInspection::getStatus, InspectionStatus.PENDING));
            return;
        }
        sample(task, qty);
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate()
                .set(MesInspection::getInspectQty, task.getInspectQty()).set(MesInspection::getSampleQty, task.getSampleQty())
                .set(MesInspection::getPlanId, task.getPlanId()).set(MesInspection::getSampleCode, task.getSampleCode())
                .set(MesInspection::getAcceptQty, task.getAcceptQty()).set(MesInspection::getRejectQty, task.getRejectQty())
                .eq(MesInspection::getId, task.getId()).eq(MesInspection::getStatus, InspectionStatus.PENDING));
    }

    private void sample(MesInspection task, BigDecimal qty) {
        QmsViews.PlanMatch match = planService.match(task.getType(), task.getMaterialId(), qty);
        task.setInspectQty(qty);
        task.setPlanId(match == null ? null : match.plan().getId());
        task.setSampleQty(match == null ? qty : match.sampleQty());
        task.setSampleCode(match == null ? null : match.sampleCode());
        task.setAcceptQty(match == null ? null : match.acceptQty());
        task.setRejectQty(match == null ? null : match.rejectQty());
    }
}
