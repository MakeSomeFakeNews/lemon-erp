package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsInspectionDefect;
import com.lemon.erp.modules.mes.entity.QmsInspectionItem;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionDefectMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionItemMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.WorkOrderClosedEvent;
import com.lemon.erp.modules.mes.model.WorkOrderCompletedEvent;
import com.lemon.erp.modules.scm.event.TradeDocConfirmedEvent;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.model.IncomingHoldChanged;
import com.lemon.erp.modules.wms.service.StockHoldService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private final InspectionTasks tasks;
    private final FqcCoverageService fqcService;
    private final QmsInspectionItemMapper itemMapper;
    private final QmsInspectionDefectMapper defectMapper;
    private final StockHoldService holdService;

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
            MesInspection task = tasks.newTask(QcType.IQC, e.docNo(), (Long) lot.get(0), qty);
            task.setBatchNo(StringUtils.hasText((String) lot.get(1)) ? (String) lot.get(1) : null);
            task.setSupplierId(e.partnerId());
            inspectionMapper.insert(task);
        });
    }

    /** 退货或手工放行后，剩余待检量重新抽样。已有草稿仅失效旧页面，保留原结论以便核对 */
    @EventListener
    public void onIncomingHoldChanged(IncomingHoldChanged event) {
        String batch = StringUtils.hasText(event.batchNo()) ? event.batchNo() : null;
        List<MesInspection> open = inspectionMapper.selectOpenIqc(event.sourceNo(), event.materialId(), event.batchNo());
        boolean pending = false;
        for (MesInspection i : open) {
            if (i.getStatus() == InspectionStatus.PENDING) {
                tasks.changeQty(i, event.pendingQty());
                pending = true;
            } else {
                inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate().setIncrBy(MesInspection::getRevision, 1)
                        .set(MesInspection::getLegacyEntry, 0)
                        .eq(MesInspection::getId, i.getId()));
            }
        }
        if (!pending && event.pendingQty().signum() > 0) {
            MesInspection task = tasks.newTask(QcType.IQC, event.sourceNo(), event.materialId(), event.pendingQty());
            task.setBatchNo(batch);
            task.setSupplierId(event.supplierId());
            inspectionMapper.insert(task);
        }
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
            MesInspection task = tasks.newTask(QcType.FAI, wo.getWoNo(), wo.getMaterialId(), BigDecimal.ONE);
            task.setWoId(wo.getId());
            task.setWoOpId(op.getId());
            inspectionMapper.insert(task);
        }
        if (last && goodQty.signum() > 0) {
            fqcService.onReport(wo, reportId, goodQty);
        }
    }

    /** 手工新建检验单后：替代同一来源的待检任务（来料按物料和批次，首件按工序，成品扣减数量） */
    void replacedBy(MesInspection i) {
        if (i.getType() == QcType.FQC && i.getWoId() != null) {
            fqcService.onCreated(i);
        } else if (i.getType() == QcType.IQC && i.getSourceNo() != null || i.getType() == QcType.FAI) {
            inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                    .eq(MesInspection::getStatus, InspectionStatus.PENDING)
                    .eq(MesInspection::getType, i.getType())
                    .eq(MesInspection::getSourceNo, i.getSourceNo())
                    .eq(MesInspection::getMaterialId, i.getMaterialId())
                    .eq(i.getType() == QcType.FAI, MesInspection::getWoOpId, i.getWoOpId())
                    .isNull(i.getType() == QcType.IQC && i.getBatchNo() == null, MesInspection::getBatchNo)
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
        MesInspection task = tasks.newTask(QcType.OQC, deliveryNo, materialId, qty);
        task.setBatchNo(batchNo);
        inspectionMapper.insert(task);
    }

    /** 工序委外收回检验：过程检验任务，检验结果由 {@link MesInspectionService} 确认时处理委外的待检数量 */
    Long createForOutsource(MesWorkOrder wo, Long opId, Long supplierId, BigDecimal qty, Long logId, String orderNo) {
        MesInspection task = tasks.newTask(QcType.IPQC, wo.getWoNo(), wo.getMaterialId(), qty);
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

    private void deletePending(Long woId) {
        fqcService.unlinkPending(woId);
        inspectionMapper.delete(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getWoId, woId).eq(MesInspection::getStatus, InspectionStatus.PENDING));
    }
}
