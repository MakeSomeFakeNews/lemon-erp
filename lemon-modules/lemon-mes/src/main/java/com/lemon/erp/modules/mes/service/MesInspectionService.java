package com.lemon.erp.modules.mes.service;

import java.util.TreeMap;
import java.util.Collection;
import org.springframework.transaction.annotation.Isolation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.dict.DictLookup;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.mes.dto.InspectionItemRequest;
import com.lemon.erp.modules.mes.dto.InspectionQuery;
import com.lemon.erp.modules.mes.dto.InspectionRequest;
import com.lemon.erp.modules.mes.dto.QmsViews;
import com.lemon.erp.modules.mes.dto.QualitySummary;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesWoMaterial;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsInspectionDefect;
import com.lemon.erp.modules.mes.entity.QmsInspectionItem;
import com.lemon.erp.modules.mes.entity.QmsInspectionPlan;
import com.lemon.erp.modules.mes.entity.QmsInspectionPlanItem;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesWoMaterialMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionDefectMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionItemMapper;
import com.lemon.erp.modules.mes.mapper.QmsInspectionPlanMapper;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.ItemMethod;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.QualitySummaryBy;
import com.lemon.erp.modules.scm.service.ScmQueryService;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.StockHoldService;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 质量检验：来料检验（IQC）填采购入库单号自动带出供应商，过程 / 成品 / 首件检验（IPQC / FQC / FAI）填工单号关联工单，
 * 首件检验还要选择工单工序；出货检验（OQC）填发货通知单号，不合格时冻结拣出的库存。
 * <ul>
 *     <li>有检验方案时按方案计算抽样数量与 Ac / Re，逐项记录结果：关键项目不合格或不合格数超过 Ac 判为不合格</li>
 *     <li>没有方案时手工填写抽检数量、不良数量和结论</li>
 *     <li>确认后：来料检验放行或保持冻结；不合格自动生成不合格品处理单</li>
 * </ul>
 * 采购入库、报工后自动生成待检的检验单，见 {@link MesInspectionTaskService}。统计按检验类型、按供应商汇总批次合格率与抽样不良率
 */
@Service
@RequiredArgsConstructor
public class MesInspectionService {

    /** 检验单号的编码规则标识 */
    public static final String DOC_NO = "ZJ";

    private final MesInspectionMapper inspectionMapper;
    private final QmsInspectionItemMapper itemMapper;
    private final QmsInspectionDefectMapper defectMapper;
    private final DictLookup dictLookup;
    private final QmsInspectionPlanMapper planMapper;
    private final QmsPlanService planService;
    private final QmsNcrService ncrService;
    private final MesWorkOrderMapper workOrderMapper;
    private final MesWoOpMapper woOpMapper;
    private final WmsMaterialService materialService;
    private final ScmQueryService scmQueryService;
    private final DocNoService docNoService;
    private final MesWoMaterialMapper woMaterialMapper;
    private final StockHoldService holdService;
    private final MessageSender messageSender;
    private final MesInspectionTaskService taskService;
    private final FqcCoverageService fqcService;
    private final OqcCoverageService oqcService;
    private final MesShipmentInspection shipmentInspection;
    private final MesOpOutsourceService outsourceService;

    public PageResult<MesInspection> page(long current, long size, InspectionQuery query) {
        Page<MesInspection> page = Page.of(current, size);
        inspectionMapper.selectPageList(page, query);
        return PageResult.of(page);
    }

    public MesInspection get(Long id) {
        MesInspection inspection = id == null ? null : inspectionMapper.selectById(id);
        if (inspection == null) {
            throw new BizException("mes.error.inspectionDoesNotExist");
        }
        return inspection;
    }

    /** 详情：含逐项检验结果 */
    public MesInspection detail(Long id) {
        MesInspection inspection = get(id);
        inspection.setItems(itemMapper.selectList(Wrappers.<QmsInspectionItem>lambdaQuery()
                .eq(QmsInspectionItem::getInspectionId, id).orderByAsc(QmsInspectionItem::getSeq)));
        inspection.setDefects(defects(inspection));
        if (Decimals.positive(inspection.getUnfrozenQty())) {
            String note = Messages.get("mes.text.oqcUnfrozen", inspection.getUnfrozenQty().stripTrailingZeros().toPlainString());
            inspection.setDefectDesc(StringUtils.hasText(inspection.getDefectDesc()) ? inspection.getDefectDesc() + "；" + note : note); // i18n-ignore
        }
        return inspection;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(InspectionRequest req) {
        lock(List.of(), req);
        Prepared p = prepare(req, null);
        MesInspection inspection = p.inspection();
        inspection.setInspNo(docNoService.next(DOC_NO));
        inspection.setStatus(InspectionStatus.DRAFT);
        inspection.setCreateBy(SecurityUtils.getUserId());
        inspectionMapper.insert(inspection);
        saveItems(inspection.getId(), p.items());
        saveDefects(inspection.getId(), p.defects());
        taskService.replacedBy(inspection);
        refreshShipmentTasks(List.of(inspection));
        return inspection.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long update(Long id, InspectionRequest req) {
        lock(List.of(id), req);
        MesInspection old = getDraft(id);
        boolean pending = old.getStatus() == InspectionStatus.PENDING;
        checkRevision(old, req.revision());
        if (old.getPlanId() != null && req.planId() == null
                && (req.revision() == null || !old.getPlanId().equals(req.manualFromPlanId()))) {
            throw new BizException("mes.error.inspectionManualSwitch");
        }
        Prepared p = prepare(req, old);
        MesInspection inspection = p.inspection();
        checkShipmentEdit(old, inspection, req.revision());
        boolean quantityEdit = !pending && legacyQuantityEdit(old, inspection);
        if (!pending && req.revision() == null && !quantityEdit && (old.getRevision() > 0
                || (old.getType() == QcType.OQC && old.getResult() == QcResult.FAIL && inspection.getResult() != QcResult.FAIL))) {
            throw new BizException("mes.error.inspectionChanged", old.getInspNo());
        }
        // 兼容无版本的首次录入、生产检验和数量重送。出货草稿改变判定后，确认也须携带本次保存的版本。
        boolean legacy = req.revision() == null && (pending || quantityEdit || old.getType() != QcType.OQC);
        if (old.getType() == QcType.IQC && old.getSourceNo() != null
                && (inspection.getType() != QcType.IQC || !old.getSourceNo().equals(inspection.getSourceNo())
                || !old.getMaterialId().equals(inspection.getMaterialId())
                || (old.getBatchNo() != null && !old.getBatchNo().equals(inspection.getBatchNo())))) {
            throw new BizException("mes.error.iqcSourceChanged");
        }
        if (old.getOutsourceLogId() != null) {
            // 工序委外收回检验：类型、工单、数量由收回记录决定，不能修改
            if (inspection.getType() != old.getType() || !old.getWoId().equals(inspection.getWoId())
                    || !old.getMaterialId().equals(inspection.getMaterialId()) || old.getInspectQty().compareTo(inspection.getInspectQty()) != 0) {
                throw new BizException("mes.error.outsourceInspectionCannotChange");
            }
            inspection.setWoOpId(old.getWoOpId());
            inspection.setSupplierId(old.getSupplierId());
        }
        int changed = inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate()
                .setIncrBy(MesInspection::getRevision, 1)
                .set(MesInspection::getLegacyEntry, legacy ? 1 : 0)
                .set(MesInspection::getType, inspection.getType())
                .set(MesInspection::getSourceNo, inspection.getSourceNo())
                .set(MesInspection::getSupplierId, inspection.getSupplierId())
                .set(MesInspection::getWoId, inspection.getWoId())
                .set(MesInspection::getWoOpId, inspection.getWoOpId())
                .set(MesInspection::getPlanId, inspection.getPlanId())
                .set(MesInspection::getPlanRevision, inspection.getPlanRevision())
                .set(MesInspection::getSampleCode, inspection.getSampleCode())
                .set(MesInspection::getAcceptQty, inspection.getAcceptQty())
                .set(MesInspection::getRejectQty, inspection.getRejectQty())
                .set(MesInspection::getMaterialId, inspection.getMaterialId())
                .set(MesInspection::getBatchNo, inspection.getBatchNo())
                .set(MesInspection::getPickSnapshot, inspection.getPickSnapshot())
                .set(MesInspection::getInspectSerials, inspection.getInspectSerials())
                .set(MesInspection::getInspectQty, inspection.getInspectQty())
                .set(MesInspection::getSampleQty, inspection.getSampleQty())
                .set(MesInspection::getDefectQty, inspection.getDefectQty())
                .set(MesInspection::getResult, inspection.getResult())
                .set(MesInspection::getDefectType, inspection.getDefectType())
                .set(MesInspection::getDefectDesc, inspection.getDefectDesc())
                .set(MesInspection::getInspectDate, inspection.getInspectDate())
                .set(MesInspection::getRemark, inspection.getRemark())
                // 待检任务录入结果后成为草稿，检验员为录入人
                .set(MesInspection::getStatus, InspectionStatus.DRAFT)
                .set(pending, MesInspection::getCreateBy, SecurityUtils.getUserId())
                .eq(MesInspection::getId, id).eq(MesInspection::getRevision, old.getRevision()));
        if (changed != 1) {
            throw new BizException("mes.error.inspectionChanged", old.getInspNo());
        }
        DetailLines.replace(itemMapper, QmsInspectionItem::getInspectionId, id, p.items(), QmsInspectionItem::setInspectionId,
                itemMapper::insertBatch);
        DetailLines.replace(defectMapper, QmsInspectionDefect::getInspectionId, id, p.defects(), QmsInspectionDefect::setInspectionId,
                defectMapper::insertBatch);
        MesInspection now = get(id);
        fqcService.onUpdated(old, now);
        if (now.getType() == QcType.IQC) {
            taskService.replacedBy(now);
        }
        refreshShipmentTasks(List.of(old, now));
        return now.getRevision();
    }

    /** 出货检验：序列号不能靠重存重新绑定。旧版数量制接口保留显式重存后的重新送检语义 */
    private static void checkShipmentEdit(MesInspection old, MesInspection now, Long revision) {
        if (old.getType() != QcType.OQC || old.getSourceNo() == null) {
            return;
        }
        if ((old.getStatus() == InspectionStatus.DRAFT && old.getPickSnapshot() == null)
                || (revision == null && (old.getInspectSerials() != null || now.getInspectSerials() != null
                || (old.getStatus() == InspectionStatus.PENDING && old.getRevision() != 0L)))) {
            throw new BizException("mes.error.oqcDraftReinspect", old.getInspNo());
        }
        if (old.getStatus() == InspectionStatus.DRAFT
                && (now.getType() != QcType.OQC || !old.getSourceNo().equals(now.getSourceNo())
                || !old.getMaterialId().equals(now.getMaterialId()) || !Objects.equals(old.getBatchNo(), now.getBatchNo())
                || (revision != null && !old.getPickSnapshot().equals(now.getPickSnapshot())))) {
            throw new BizException("mes.error.oqcDraftReinspect", old.getInspNo());
        }
    }

    /** 旧版成品、数量制出货检验允许显式调整送检量或按新拣货重新送检，不得替换已保存的判定。 */
    private static boolean legacyQuantityEdit(MesInspection old, MesInspection now) {
        return (old.getType() == QcType.OQC || old.getType() == QcType.FQC)
                && old.getType() == now.getType() && old.getResult() == now.getResult()
                && old.getPlanId() == null && now.getPlanId() == null
                && old.getInspectSerials() == null && now.getInspectSerials() == null
                && old.getMaterialId().equals(now.getMaterialId()) && Objects.equals(old.getSourceNo(), now.getSourceNo())
                && Objects.equals(old.getBatchNo(), now.getBatchNo());
    }

    /** 查询和校验都在行锁内完成。已按版本保存的草稿不能降级为无版本编辑或确认。 */
    private static void checkRevision(MesInspection i, Long revision) {
        if (revision != null) {
            if (!revision.equals(i.getRevision())) {
                throw new BizException("mes.error.inspectionChanged", i.getInspNo());
            }
            return;
        }
        if (i.getRevision() == 0L || Integer.valueOf(1).equals(i.getLegacyEntry())) {
            return;
        }
        // 生产待检任务随报工自动改量，尚无检验员录入的结论。
        if (i.getStatus() == InspectionStatus.PENDING && i.getType() != QcType.OQC && i.getType() != QcType.IQC) {
            return;
        }
        // 已作废的出货草稿由实物校验拦截。原判退可仅登记历史，不能新增冻结或放行。
        if (i.getStatus() == InspectionStatus.DRAFT && i.getType() == QcType.OQC
                && i.getSourceNo() != null && i.getPickSnapshot() == null) {
            return;
        }
        throw new BizException("mes.error.inspectionChanged", i.getInspNo());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(List<Long> ids) {
        lock(ids, null);
        List<MesInspection> olds = ids.stream().distinct().map(this::getDraft).toList();
        if (olds.stream().anyMatch(i -> i.getOutsourceLogId() != null)) {
            throw new BizException("mes.error.outsourceInspectionCannotDelete");
        }
        inspectionMapper.deleteByIds(ids);
        itemMapper.delete(Wrappers.<QmsInspectionItem>lambdaQuery().in(QmsInspectionItem::getInspectionId, ids));
        defectMapper.delete(Wrappers.<QmsInspectionDefect>lambdaQuery().in(QmsInspectionDefect::getInspectionId, ids));
        olds.forEach(fqcService::onDeleted);
        // 删除待检任务的，不再自动生成
        refreshShipmentTasks(olds.stream().filter(i -> i.getStatus() == InspectionStatus.DRAFT).toList());
    }

    /**
     * 先按顺序锁定涉及的工单、发货通知（修改前、修改后），再锁定检验单，之后重新读取。全部检验类型的编辑、确认、删除依次处理，
     * 并与报工、撤销、委外收发、完工入库，以及拣货、出库串行
     */
    private void lock(Collection<Long> ids, InspectionRequest req) {
        Map<Long, MesInspection> before = new TreeMap<>();
        Set<Long> woIds = new HashSet<>();
        Set<String> deliveryNos = new HashSet<>();
        Set<String> receipts = new HashSet<>();
        for (Long id : ids) {
            MesInspection i = get(id);
            before.put(id, i);
            if (i.getWoId() != null) {
                woIds.add(i.getWoId());
            }
            if (i.getType() == QcType.OQC) {
                deliveryNos.add(i.getSourceNo());
            } else if (i.getType() == QcType.IQC && i.getSourceNo() != null) {
                receipts.add(i.getSourceNo());
            }
        }
        if (req != null && req.type() == QcType.OQC && StringUtils.hasText(req.sourceNo())) {
            deliveryNos.add(req.sourceNo().trim());
        } else if (req != null && req.type() == QcType.IQC && StringUtils.hasText(req.sourceNo())) {
            receipts.add(req.sourceNo().trim());
        }
        if (req != null && req.type() != QcType.IQC && req.type() != QcType.OQC && StringUtils.hasText(req.sourceNo())) {
            MesWorkOrder wo = workOrderMapper.selectOne(Wrappers.<MesWorkOrder>lambdaQuery().select(MesWorkOrder::getId)
                    .eq(MesWorkOrder::getWoNo, req.sourceNo().trim()));
            if (wo != null) {
                woIds.add(wo.getId());
            }
        }
        fqcService.lock(woIds);
        oqcService.lock(deliveryNos);
        holdService.lockReceipts(receipts);
        before.forEach((id, old) -> {
            MesInspection now = inspectionMapper.selectForUpdate(id);
            if (now == null) {
                throw new BizException("mes.error.inspectionDoesNotExist");
            }
            if (!Objects.equals(now.getWoId(), old.getWoId()) || now.getType() != old.getType() || !Objects.equals(now.getSourceNo(), old.getSourceNo())) {
                throw new BizException("mes.error.inspectionChanged", now.getInspNo());
            }
        });
    }

    /**
     * 确认：检验结论生效，之后不能修改、删除。来料检验合格、让步接收放行待检库存，不合格保持冻结并通知采购；
     * 不合格的检验自动生成不合格品处理单
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void confirm(Long id, Long revision) {
        lock(List.of(id), null);
        MesInspection i = getDraft(id);
        checkRevision(i, revision);
        if (i.getStatus() == InspectionStatus.PENDING) {
            throw new BizException("mes.error.enterInspectionResultFirst", i.getInspNo());
        }
        if (i.getSampleQty() == null || i.getSampleQty().signum() <= 0) {
            throw new BizException("mes.valid.sampleQuantityMustGreater");
        }
        if (FqcCoverageService.woOf(i) != null) {
            MesWorkOrder wo = workOrderMapper.selectById(i.getWoId());
            if (wo == null) {
                throw new BizException("mes.error.inspectionWorkOrderDeleted", i.getInspNo());
            }
            if (!wo.getMaterialId().equals(i.getMaterialId())) {
                throw new BizException("mes.error.materialFinalFirstArticleInspectionsMust");
            }
        }
        checkMeasured(i);
        boolean shipment = i.getType() == QcType.OQC && i.getSourceNo() != null;
        BigDecimal shipmentQty = shipment ? oqcService.confirm(i) : BigDecimal.ZERO;
        if (!StatusTransitions.tryChange(inspectionMapper, MesInspection::getId, id, MesInspection::getStatus, InspectionStatus.DRAFT,
                InspectionStatus.CONFIRMED,
                w -> w.set(MesInspection::getConfirmBy, SecurityUtils.getUserId()).set(MesInspection::getConfirmTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.inspectionChanged", i.getInspNo());
        }
        boolean pass = i.getResult() != QcResult.FAIL;
        if (i.getType() == QcType.IQC && i.getSourceNo() != null) {
            int holds = holdService.inspect(i.getSourceNo(), i.getMaterialId(), i.getBatchNo(), i.getInspectQty(), pass, i.getInspNo());
            if (!pass && holds > 0) {
                WmsMaterial m = materialService.get(i.getMaterialId());
                messageSender.sendToPermission("scm:purchaseReturn:add", MessageSender.Message.of(MessageCategory.ALERT,
                        "来料检验不合格：" + m.getCode() + " " + m.getName(), // i18n-ignore
                        "采购入库单 " + i.getSourceNo() + " 的 " + m.getName() + " 检验不合格（" + i.getInspNo() + "），库存已冻结，请评审处置", // i18n-ignore
                        "/qms/ncr"));
            }
        }
        if (FqcCoverageService.woOf(i) != null) {
            fqcService.onConfirmed(i);
        }
        if (!pass) {
            BigDecimal qty = shipment ? shipmentQty : ncrQty(i);
            // 送检后全部撤销报工的成品检验单、已经在其他处理单中处置的出货检验，没有需要处置的产品
            if (qty.signum() > 0) {
                ncrService.createFromInspection(i, qty);
            }
        } else if (i.getOutsourceLogId() != null) {
            outsourceService.acceptChecked(i.getOutsourceLogId(), i.getInspectQty(), i.getInspectDate());
        }
        refreshShipmentTasks(List.of(i));
    }

    /**
     * 不合格品处理单的数量，按实际存在的产品：成品检验为对应到报工、已入库的数量（见 {@link FqcCoverageService#presentQty}）；
     * 来料、出货、工序委外收回为送检批量；过程、首件为不良数（没有时为送检数量），检验的是工单产品时不超过工单数量
     */
    private BigDecimal ncrQty(MesInspection i) {
        if (FqcCoverageService.woOf(i) != null) {
            return fqcService.presentQty(i);
        }
        boolean lot = i.getType() == QcType.IQC || i.getType() == QcType.FQC || i.getType() == QcType.OQC || i.getOutsourceLogId() != null;
        if (lot) {
            return i.getInspectQty();
        }
        BigDecimal qty = Decimals.nz(i.getDefectQty()).signum() == 0 ? i.getInspectQty() : i.getDefectQty();
        MesWorkOrder wo = i.getWoId() == null ? null : workOrderMapper.selectById(i.getWoId());
        return wo != null && wo.getMaterialId().equals(i.getMaterialId()) ? qty.min(wo.getQty()) : qty;
    }

    public List<QualitySummary> summary(QualitySummaryBy by, LocalDate beginDate, LocalDate endDate) {
        return by == QualitySummaryBy.SUPPLIER ? inspectionMapper.selectSummaryBySupplier(beginDate, endDate)
                : inspectionMapper.selectSummaryByType(beginDate, endDate);
    }

    // ---------------------------------------------------------------- 内部

    /** 出货检验单变化后，重新核算发货通知的检验任务 */
    private void refreshShipmentTasks(List<MesInspection> changed) {
        changed.stream().filter(i -> i.getType() == QcType.OQC && i.getSourceNo() != null).map(MesInspection::getSourceNo).distinct()
                .forEach(shipmentInspection::refreshTasks);
    }

    private record Prepared(MesInspection inspection, List<QmsInspectionItem> items, List<QmsInspectionDefect> defects) {
    }

    private MesInspection getDraft(Long id) {
        MesInspection i = get(id);
        if (i.getStatus() == InspectionStatus.CONFIRMED) {
            throw new BizException("mes.error.inspectionConfirmedCannotModifiedDeleted", i.getInspNo());
        }
        return i;
    }

    /** 确认前：定量项目的实测值个数须等于抽样数量（草稿可以先录一部分），抽样数量超过 {@link InspectionItemRequest#MAX_MEASURED} 时录满该个数 */
    private void checkMeasured(MesInspection i) {
        if (i.getPlanId() == null) {
            return;
        }
        QmsViews.PlanMatch sampling = requirePlan(i.getPlanId(), i.getType(), i.getMaterialId(), i.getInspectQty());
        List<QmsInspectionItem> saved = detail(i.getId()).getItems();
        Map<Long, QmsInspectionPlanItem> expected = checkPlanItems(sampling.plan(), saved.stream().map(QmsInspectionItem::getPlanItemId).toList());
        if (!sameRevision(i.getPlanRevision(), sampling.plan().getRevision())
                || i.getSampleQty().compareTo(sampling.sampleQty()) != 0 || !Objects.equals(i.getAcceptQty(), sampling.acceptQty())
                || !Objects.equals(i.getRejectQty(), sampling.rejectQty())) {
            throw new BizException("mes.error.inspectionPlanChanged");
        }
        int required = (int) Math.min(InspectionItemRequest.MAX_MEASURED, QmsPlanService.sampleCount(sampling.sampleQty()));
        for (QmsInspectionItem item : saved) {
            QmsInspectionPlanItem spec = expected.get(item.getPlanItemId());
            if (spec.getMethod() != item.getMethod() || !Objects.equals(spec.getCritical(), item.getCritical())) {
                throw new BizException("mes.error.inspectionPlanChanged");
            }
            if (spec.getMethod() == ItemMethod.QUANTITATIVE) {
                int count = StringUtils.hasText(item.getMeasured()) ? item.getMeasured().split(",").length : 0;
                if (count != required) {
                    throw new BizException("mes.error.measuredCountNotMatchSample", item.getName(), required, count);
                }
            }
        }
        // 旧草稿也须按保存的明细复核，防止历史合计溢出的错误结论在升级后确认。
        Judgment expectedResult = judge(sampling, saved);
        if (i.getResult() != expectedResult.result() || i.getDefectQty().compareTo(expectedResult.defectQty()) != 0) {
            throw new BizException("mes.error.inspectionPlanChanged");
        }
    }

    private Prepared prepare(InspectionRequest req, MesInspection old) {
        WmsMaterial material = materialService.get(req.materialId());
        MesInspection i = new MesInspection();
        i.setType(req.type());
        String sourceNo = StringUtils.hasText(req.sourceNo()) ? req.sourceNo().trim() : null;
        i.setSourceNo(sourceNo);
        if (req.type() == QcType.FAI && sourceNo == null) {
            throw new BizException("mes.error.enterWorkOrderNoFirstArticle");
        }
        // 先校验数量与判定，再校验来源单据
        List<QmsInspectionItem> items = req.planId() != null ? judgeByPlan(i, req, old) : judgeManually(i, req);
        if (sourceNo != null) {
            if (req.type() == QcType.IQC) {
                fillIqcSource(i, sourceNo, req);
            } else if (req.type() == QcType.OQC) {
                i.setBatchNo(material.isBatchManaged() ? oqcService.batchOf(sourceNo, req.materialId(), req.batchNo()) : null);
                oqcService.prepare(i, OqcCoverageService.Key.of(req.materialId(), i.getBatchNo()), req.inspectQty(), material.isSerialManaged(), old);
            } else {
                fillWoSource(i, sourceNo, req);
            }
        }
        i.setMaterialId(req.materialId());
        if (StringUtils.hasText(req.batchNo()) && (sourceNo == null || req.type() != QcType.OQC)) {
            i.setBatchNo(req.batchNo().trim());
        }
        i.setInspectQty(req.inspectQty());
        List<QmsInspectionDefect> defects = toDefects(i, req);
        // 主要不良类型：数量最多的一种（数量相同取先填的）
        i.setDefectType(defects.stream().reduce((a, b) -> b.getQty().compareTo(a.getQty()) > 0 ? b : a).map(QmsInspectionDefect::getDefectType)
                .orElse(StringUtils.hasText(req.defectType()) ? req.defectType() : null));
        i.setDefectDesc(req.defectDesc());
        i.setInspectDate(req.inspectDate());
        i.setRemark(req.remark());
        return new Prepared(i, items, defects);
    }

    /** 每种不良一行，数量不超过抽检数量（同一件可能有多种不良，合计可以大于不良数量） */
    private List<QmsInspectionDefect> toDefects(MesInspection i, InspectionRequest req) {
        List<InspectionRequest.Defect> reqs = req.defects() == null ? List.of() : req.defects();
        if (reqs.stream().map(InspectionRequest.Defect::defectType).distinct().count() < reqs.size()) {
            throw new BizException("mes.error.defectTypeDuplicated");
        }
        return reqs.stream().map(r -> {
            dictLookup.check("mes_defect_type", r.defectType(), "mes.label.defectType");
            if (r.qty().compareTo(i.getSampleQty()) > 0) {
                throw new BizException("mes.error.defectQuantityCannotExceedSampleQuantity");
            }
            QmsInspectionDefect d = new QmsInspectionDefect();
            d.setDefectType(r.defectType());
            d.setQty(r.qty());
            return d;
        }).toList();
    }

    /** 不良明细；没有明细的（只选了主要不良类型的历史检验单）按主要不良类型和不良数量返回一行 */
    private List<QmsInspectionDefect> defects(MesInspection i) {
        List<QmsInspectionDefect> list = defectMapper.selectList(Wrappers.<QmsInspectionDefect>lambdaQuery()
                .eq(QmsInspectionDefect::getInspectionId, i.getId()).orderByAsc(QmsInspectionDefect::getId));
        if (list.isEmpty() && i.getDefectType() != null && i.getDefectQty().signum() > 0) {
            QmsInspectionDefect d = new QmsInspectionDefect();
            d.setDefectType(i.getDefectType());
            d.setQty(i.getDefectQty());
            return List.of(d);
        }
        return list;
    }

    private void saveDefects(Long inspectionId, List<QmsInspectionDefect> defects) {
        if (!defects.isEmpty()) {
            defects.forEach(d -> d.setInspectionId(inspectionId));
            defectMapper.insertBatch(defects);
        }
    }

    private void fillIqcSource(MesInspection i, String sourceNo, InspectionRequest req) {
        Long supplierId = scmQueryService.purchaseInSupplier(sourceNo);
        if (supplierId == null) {
            throw new BizException("mes.error.purchaseReceiptDoesNotExist", sourceNo);
        }
        BigDecimal received = scmQueryService.purchaseInQty(sourceNo, req.materialId());
        if (received.signum() == 0) {
            throw new BizException("mes.error.purchaseReceiptDoesNotContainMaterial", sourceNo);
        }
        if (req.inspectQty().compareTo(received) > 0) {
            throw new BizException("mes.error.lotQuantityCannotExceedReceivedQuantity", received.stripTrailingZeros().toPlainString());
        }
        i.setBatchNo(holdService.checkIncomingLot(sourceNo, req.materialId(), req.batchNo(), req.inspectQty()));
        i.setSupplierId(supplierId);
    }

    private void fillWoSource(MesInspection i, String sourceNo, InspectionRequest req) {
        MesWorkOrder wo = workOrderMapper.selectOne(Wrappers.<MesWorkOrder>lambdaQuery().eq(MesWorkOrder::getWoNo, sourceNo));
        if (wo == null) {
            throw new BizException("mes.error.workOrderDoesNotExist", sourceNo);
        }
        // 成品、首件检验：工单产品；过程检验：工单产品或工单用料
        boolean product = wo.getMaterialId().equals(req.materialId());
        if ((req.type() == QcType.FQC || req.type() == QcType.FAI) && !product) {
            throw new BizException("mes.error.materialFinalFirstArticleInspectionsMust");
        }
        if (req.type() == QcType.IPQC && !product && !woMaterialMapper.exists(Wrappers.<MesWoMaterial>lambdaQuery()
                .eq(MesWoMaterial::getWoId, wo.getId()).eq(MesWoMaterial::getMaterialId, req.materialId()))) {
            throw new BizException("mes.error.materialProcessInspectionMustWorkOrder");
        }
        i.setWoId(wo.getId());
        if (req.type() == QcType.FAI) {
            MesWoOp op = req.woOpId() == null ? null : woOpMapper.selectById(req.woOpId());
            if (op == null || !op.getWoId().equals(wo.getId())) {
                throw new BizException("mes.error.selectOperationWorkOrder", sourceNo);
            }
            i.setWoOpId(op.getId());
        }
    }

    /** 无检验方案：手工填写的抽检数量、不良数量、结论 */
    private List<QmsInspectionItem> judgeManually(MesInspection i, InspectionRequest req) {
        if (req.items() != null && !req.items().isEmpty()) {
            throw new BizException("mes.error.inspectionManualSwitch");
        }
        if (req.sampleQty() == null) {
            throw new BizException("mes.error.enterSampleQuantity");
        }
        if (req.result() == null) {
            throw new BizException("mes.error.selectConclusion");
        }
        BigDecimal defect = Decimals.nz(req.defectQty());
        if (req.sampleQty().compareTo(req.inspectQty()) > 0) {
            throw new BizException("mes.error.sampleQuantityCannotExceedLotQuantity");
        }
        if (defect.compareTo(req.sampleQty()) > 0) {
            throw new BizException("mes.error.defectQuantityCannotExceedSampleQuantity");
        }
        i.setSampleQty(req.sampleQty());
        i.setDefectQty(defect);
        i.setResult(req.result());
        return List.of();
    }

    /** 保存和确认使用同一套匹配规则，包括启用状态、专属物料、上级分类及方案优先级 */
    private QmsViews.PlanMatch requirePlan(Long planId, QcType type, Long materialId, BigDecimal qty) {
        QmsInspectionPlan plan = planMapper.selectForUpdate(planId);
        if (plan == null) {
            throw new BizException("mes.error.inspectionPlanDoesNotExist");
        }
        if (plan.getInspType() != type) {
            throw new BizException("mes.error.inspectionPlanNotInspectionType", plan.getName());
        }
        QmsViews.PlanMatch match = planService.match(type, materialId, qty);
        if (match == null || !planId.equals(match.plan().getId())) {
            throw new BizException("mes.error.inspectionPlanChanged");
        }
        // 升级前保存的方案可能无法判退，修改方案后才能录入、确认
        if (match.plan().getItems().stream().anyMatch(p -> p.getMethod() == ItemMethod.QUANTITATIVE)) {
            QmsPlanService.requireRejectable(match.acceptQty());
        }
        return match;
    }

    /** 每个方案项目恰有一条结果，不能以重复的普通项目替代关键项目 */
    private static Map<Long, QmsInspectionPlanItem> checkPlanItems(QmsInspectionPlan plan, List<Long> ids) {
        Map<Long, QmsInspectionPlanItem> items = plan.getItems().stream()
                .collect(Collectors.toMap(QmsInspectionPlanItem::getId, Function.identity()));
        if (items.isEmpty() || ids.size() != items.size() || !items.keySet().equals(new HashSet<>(ids))) {
            throw new BizException("mes.error.enterResultsEachItemInspectionPlan");
        }
        return items;
    }

    /**
     * 按检验方案：抽样数量、Ac / Re 由方案和送检数量计算；不合格数 = 各项目不合格样本数合计，
     * 关键项目不合格或不合格数 ≥ Re 判为不合格
     */
    private List<QmsInspectionItem> judgeByPlan(MesInspection i, InspectionRequest req, MesInspection old) {
        QmsViews.PlanMatch sampling = requirePlan(req.planId(), req.type(), req.materialId(), req.inspectQty());
        Long version = sampling.plan().getRevision();
        if (!sameRevision(req.planRevision(), version)) {
            throw new BizException("mes.error.inspectionPlanChanged");
        }
        List<InspectionItemRequest> reqs = req.items() == null ? List.of() : req.items();
        Map<Long, QmsInspectionPlanItem> planItems = checkPlanItems(sampling.plan(), reqs.stream().map(InspectionItemRequest::planItemId).toList());
        if (old != null && old.getStatus() == InspectionStatus.DRAFT && old.getPlanId() != null
                && !(Boolean.TRUE.equals(req.reenterPlan()) && req.planRevision() != null && req.revision() != null)) {
            // 升级前的无版本草稿也必须能以原项目 ID 对应，不能将新项目缺省为合格。
            List<Long> savedIds = itemMapper.selectList(Wrappers.<QmsInspectionItem>lambdaQuery()
                            .eq(QmsInspectionItem::getInspectionId, old.getId())).stream().map(QmsInspectionItem::getPlanItemId).toList();
            if (!req.planId().equals(old.getPlanId()) || !sameRevision(old.getPlanRevision(), version)
                    || savedIds.size() != planItems.size() || !planItems.keySet().equals(new HashSet<>(savedIds))) {
                throw new BizException("mes.error.inspectionPlanChanged");
            }
        }
        List<QmsInspectionItem> items = new ArrayList<>();
        for (InspectionItemRequest r : reqs) {
            QmsInspectionPlanItem p = planItems.get(r.planItemId());
            QmsInspectionItem item = fromPlan(p);
            if (p.getMethod() == ItemMethod.QUANTITATIVE) {
                List<BigDecimal> values = r.measured() == null ? List.of() : r.measured().stream().filter(Objects::nonNull).toList();
                if (values.isEmpty()) {
                    throw new BizException("mes.error.enterMeasuredValues", p.getName());
                }
                item.setMeasured(values.stream().map(BigDecimal::toPlainString).collect(Collectors.joining(",")));
                item.setDefectCount((int) values.stream().filter(v -> outOfSpec(v, p)).count());
            } else {
                if (r.defectCount() == null) {
                    throw new BizException("mes.error.planDefectCountRequired", p.getName());
                }
                item.setDefectCount(r.defectCount());
            }
            item.setResult(item.getDefectCount() > 0 ? QcResult.FAIL : QcResult.PASS);
            items.add(item);
        }
        i.setPlanId(req.planId());
        i.setPlanRevision(version);
        i.setSampleCode(sampling.sampleCode());
        i.setAcceptQty(sampling.acceptQty());
        i.setRejectQty(sampling.rejectQty());
        i.setSampleQty(sampling.sampleQty());
        Judgment judgment = judge(sampling, items);
        i.setDefectQty(judgment.defectQty());
        i.setResult(judgment.result());
        return items;
    }

    private record Judgment(BigDecimal defectQty, QcResult result) {
    }

    /** 抽样量和多项缺陷合计均可能超出 int。按合计判退，入账的不合格样本数不超过抽样量。 */
    private static Judgment judge(QmsViews.PlanMatch sampling, List<QmsInspectionItem> items) {
        long sample = QmsPlanService.sampleCount(sampling.sampleQty());
        long defects = 0;
        boolean criticalFail = false;
        for (QmsInspectionItem item : items) {
            int count = item.getDefectCount();
            if (item.getMethod() == ItemMethod.QUALITATIVE && count > sample) {
                throw new BizException("mes.error.defectCountCannotExceedSampleQuantity", item.getName(), sample);
            }
            defects += count;
            criticalFail |= count > 0 && Integer.valueOf(1).equals(item.getCritical());
        }
        QcResult result = criticalFail || defects >= sampling.rejectQty() ? QcResult.FAIL : QcResult.PASS;
        return new Judgment(BigDecimal.valueOf(defects).min(sampling.sampleQty()), result);
    }

    /** 升级前的方案、未携带版本的旧请求只兼容初始规则 */
    private static boolean sameRevision(Long saved, Long current) {
        return Objects.equals(saved == null ? 0L : saved, current);
    }

    private static QmsInspectionItem fromPlan(QmsInspectionPlanItem p) {
        QmsInspectionItem item = new QmsInspectionItem();
        item.setPlanItemId(p.getId());
        item.setSeq(p.getSeq());
        item.setName(p.getName());
        item.setMethod(p.getMethod());
        item.setStandard(p.getStandard());
        item.setLowerLimit(p.getLowerLimit());
        item.setUpperLimit(p.getUpperLimit());
        item.setUnit(p.getUnit());
        item.setCritical(p.getCritical());
        return item;
    }

    private static boolean outOfSpec(BigDecimal v, QmsInspectionPlanItem p) {
        return (p.getLowerLimit() != null && v.compareTo(p.getLowerLimit()) < 0)
                || (p.getUpperLimit() != null && v.compareTo(p.getUpperLimit()) > 0);
    }

    private void saveItems(Long inspectionId, List<QmsInspectionItem> items) {
        if (items.isEmpty()) {
            return;
        }
        items.forEach(it -> it.setInspectionId(inspectionId));
        itemMapper.insertBatch(items);
    }
}
