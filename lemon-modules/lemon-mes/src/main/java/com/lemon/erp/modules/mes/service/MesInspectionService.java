package com.lemon.erp.modules.mes.service;

import java.util.TreeMap;
import java.util.Collection;
import org.springframework.transaction.annotation.Isolation;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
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
        return inspection;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(InspectionRequest req) {
        lock(List.of(), req);
        Prepared p = prepare(req);
        MesInspection inspection = p.inspection();
        inspection.setInspNo(docNoService.next(DOC_NO));
        inspection.setStatus(InspectionStatus.DRAFT);
        inspection.setCreateBy(SecurityUtils.getUserId());
        inspectionMapper.insert(inspection);
        saveItems(inspection.getId(), p.items());
        saveDefects(inspection.getId(), p.defects());
        taskService.replacedBy(inspection);
        return inspection.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, InspectionRequest req) {
        lock(List.of(id), req);
        MesInspection old = getDraft(id);
        boolean pending = old.getStatus() == InspectionStatus.PENDING;
        Prepared p = prepare(req);
        MesInspection inspection = p.inspection();
        if (old.getOutsourceLogId() != null) {
            // 工序委外收回检验：类型、工单、数量由收回记录决定，不能修改
            if (inspection.getType() != old.getType() || !old.getWoId().equals(inspection.getWoId())
                    || !old.getMaterialId().equals(inspection.getMaterialId()) || old.getInspectQty().compareTo(inspection.getInspectQty()) != 0) {
                throw new BizException("mes.error.outsourceInspectionCannotChange");
            }
            inspection.setWoOpId(old.getWoOpId());
            inspection.setSupplierId(old.getSupplierId());
        }
        inspectionMapper.update(Wrappers.<MesInspection>lambdaUpdate()
                .set(MesInspection::getType, inspection.getType())
                .set(MesInspection::getSourceNo, inspection.getSourceNo())
                .set(MesInspection::getSupplierId, inspection.getSupplierId())
                .set(MesInspection::getWoId, inspection.getWoId())
                .set(MesInspection::getWoOpId, inspection.getWoOpId())
                .set(MesInspection::getPlanId, inspection.getPlanId())
                .set(MesInspection::getSampleCode, inspection.getSampleCode())
                .set(MesInspection::getAcceptQty, inspection.getAcceptQty())
                .set(MesInspection::getRejectQty, inspection.getRejectQty())
                .set(MesInspection::getMaterialId, inspection.getMaterialId())
                .set(MesInspection::getBatchNo, inspection.getBatchNo())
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
                .eq(MesInspection::getId, id));
        DetailLines.replace(itemMapper, QmsInspectionItem::getInspectionId, id, p.items(), QmsInspectionItem::setInspectionId,
                itemMapper::insertBatch);
        DetailLines.replace(defectMapper, QmsInspectionDefect::getInspectionId, id, p.defects(), QmsInspectionDefect::setInspectionId,
                defectMapper::insertBatch);
        fqcService.onUpdated(old, get(id));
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
    }

    /**
     * 先按 ID 顺序锁定涉及的工单（修改前、修改后），再锁定检验单，之后重新读取。全部检验类型的编辑、确认、删除依次处理，
     * 并与报工、撤销、委外收发、完工入库串行
     */
    private void lock(Collection<Long> ids, InspectionRequest req) {
        Map<Long, Long> before = new TreeMap<>();
        Set<Long> woIds = new HashSet<>();
        for (Long id : ids) {
            Long woId = get(id).getWoId();
            before.put(id, woId);
            if (woId != null) {
                woIds.add(woId);
            }
        }
        if (req != null && req.type() != QcType.IQC && req.type() != QcType.OQC && StringUtils.hasText(req.sourceNo())) {
            MesWorkOrder wo = workOrderMapper.selectOne(Wrappers.<MesWorkOrder>lambdaQuery().select(MesWorkOrder::getId)
                    .eq(MesWorkOrder::getWoNo, req.sourceNo().trim()));
            if (wo != null) {
                woIds.add(wo.getId());
            }
        }
        fqcService.lock(woIds);
        before.forEach((id, woId) -> {
            MesInspection now = inspectionMapper.selectForUpdate(id);
            if (now == null) {
                throw new BizException("mes.error.inspectionDoesNotExist");
            }
            if (!Objects.equals(now.getWoId(), woId)) {
                throw new BizException("mes.error.inspectionChanged", now.getInspNo());
            }
        });
    }

    /**
     * 确认：检验结论生效，之后不能修改、删除。来料检验合格、让步接收放行待检库存，不合格保持冻结并通知采购；
     * 不合格的检验自动生成不合格品处理单
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void confirm(Long id) {
        lock(List.of(id), null);
        MesInspection i = getDraft(id);
        if (i.getStatus() == InspectionStatus.PENDING) {
            throw new BizException("mes.error.enterInspectionResultFirst", i.getInspNo());
        }
        checkMeasured(i);
        if (i.getType() == QcType.OQC && i.getSourceNo() != null) {
            checkOqcPassed(i.getSourceNo(), i.getMaterialId(), i.getBatchNo(),
                    Decimals.sum(pickedLines(i.getSourceNo(), i.getMaterialId(), i.getBatchNo()), HoldLine::qty), i.getInspectQty(), i.getResult());
        }
        if (!StatusTransitions.tryChange(inspectionMapper, MesInspection::getId, id, MesInspection::getStatus, InspectionStatus.DRAFT,
                InspectionStatus.CONFIRMED,
                w -> w.set(MesInspection::getConfirmBy, SecurityUtils.getUserId()).set(MesInspection::getConfirmTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.inspectionChanged", i.getInspNo());
        }
        boolean pass = i.getResult() != QcResult.FAIL;
        if (i.getType() == QcType.IQC && i.getSourceNo() != null) {
            int holds = holdService.inspect(i.getSourceNo(), i.getMaterialId(), i.getBatchNo(), pass, i.getInspNo());
            if (!pass && holds > 0) {
                WmsMaterial m = materialService.get(i.getMaterialId());
                messageSender.sendToPermission("scm:purchaseReturn:add", MessageSender.Message.of(MessageCategory.ALERT,
                        "来料检验不合格：" + m.getCode() + " " + m.getName(), // i18n-ignore
                        "采购入库单 " + i.getSourceNo() + " 的 " + m.getName() + " 检验不合格（" + i.getInspNo() + "），库存已冻结，请评审处置", // i18n-ignore
                        "/qms/ncr"));
            }
        }
        if (!pass && i.getType() == QcType.OQC && i.getSourceNo() != null) {
            holdService.holdRejected(i.getSourceNo(), i.getInspNo(), pickedLines(i.getSourceNo(), i.getMaterialId(), i.getBatchNo()), i.getInspectQty());
        }
        if (!pass) {
            BigDecimal qty = ncrQty(i);
            // 送检后全部撤销报工的成品检验单，没有需要处置的产品
            if (qty.signum() > 0) {
                ncrService.createFromInspection(i, qty);
            }
        } else if (i.getOutsourceLogId() != null) {
            outsourceService.acceptChecked(i.getOutsourceLogId(), i.getInspectQty(), i.getInspectDate());
        }
        if (FqcCoverageService.woOf(i) != null) {
            fqcService.onConfirmed(i);
        }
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
        int required = Math.max(1, Math.min(i.getSampleQty().intValue(), InspectionItemRequest.MAX_MEASURED));
        for (QmsInspectionItem item : detail(i.getId()).getItems()) {
            if (item.getMethod() == ItemMethod.QUANTITATIVE) {
                int count = StringUtils.hasText(item.getMeasured()) ? item.getMeasured().split(",").length : 0;
                if (count != required) {
                    throw new BizException("mes.error.measuredCountNotMatchSample", item.getName(), required, count);
                }
            }
        }
    }

    private Prepared prepare(InspectionRequest req) {
        materialService.get(req.materialId());
        MesInspection i = new MesInspection();
        i.setType(req.type());
        String sourceNo = StringUtils.hasText(req.sourceNo()) ? req.sourceNo().trim() : null;
        i.setSourceNo(sourceNo);
        if (req.type() == QcType.FAI && sourceNo == null) {
            throw new BizException("mes.error.enterWorkOrderNoFirstArticle");
        }
        // 先校验数量与判定，再校验来源单据
        List<QmsInspectionItem> items = req.planId() != null ? judgeByPlan(i, req) : judgeManually(i, req);
        if (sourceNo != null) {
            if (req.type() == QcType.IQC) {
                fillIqcSource(i, sourceNo, req);
            } else if (req.type() == QcType.OQC) {
                checkOqcSource(sourceNo, req);
            } else {
                fillWoSource(i, sourceNo, req);
            }
        }
        i.setMaterialId(req.materialId());
        i.setBatchNo(StringUtils.hasText(req.batchNo()) ? req.batchNo().trim() : null);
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
        i.setSupplierId(supplierId);
    }

    /** 出货检验：发货通知已拣货，送检数量不超过该物料（批次）的拣货数量 */
    private void checkOqcSource(String deliveryNo, InspectionRequest req) {
        BigDecimal picked = Decimals.sum(pickedLines(deliveryNo, req.materialId(), req.batchNo()), HoldLine::qty);
        if (picked.signum() == 0) {
            throw new BizException("mes.error.deliveryNotPicked", deliveryNo);
        }
        if (req.inspectQty().compareTo(picked) > 0) {
            throw new BizException("mes.error.lotQuantityExceedsPicked", picked.stripTrailingZeros().toPlainString());
        }
        checkOqcPassed(deliveryNo, req.materialId(), req.batchNo(), picked, req.inspectQty(), req.result());
    }

    /** 出货检验合格的数量合计不超过拣货数量，重复检验不能多放行；不合格的不限制（复检发现问题） */
    private void checkOqcPassed(String deliveryNo, Long materialId, String batchNo, BigDecimal picked, BigDecimal qty, QcResult result) {
        if (result == null || result == QcResult.FAIL) {
            return;
        }
        BigDecimal passed = BigDecimal.ZERO;
        for (Map<String, Object> row : inspectionMapper.selectOqcPassed(deliveryNo)) {
            if (((Number) row.get("materialId")).longValue() == materialId
                    && (!StringUtils.hasText(batchNo) || batchNo.trim().equals(row.get("batchNo")))) {
                passed = passed.add(new BigDecimal(row.get("qty").toString()));
            }
        }
        if (passed.add(qty).compareTo(picked) > 0) {
            throw new BizException("mes.error.oqcPassExceedsPicked", picked.stripTrailingZeros().toPlainString(), passed.stripTrailingZeros().toPlainString());
        }
    }

    private List<HoldLine> pickedLines(String deliveryNo, Long materialId, String batchNo) {
        return scmQueryService.pickedLines(deliveryNo).stream().filter(l -> l.materialId().equals(materialId))
                .filter(l -> !StringUtils.hasText(batchNo) || batchNo.trim().equals(l.batchNo())).toList();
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

    /**
     * 按检验方案：抽样数量、Ac / Re 由方案和送检数量计算；不合格数 = 各项目不合格样本数合计，
     * 关键项目不合格或不合格数 ≥ Re 判为不合格
     */
    private List<QmsInspectionItem> judgeByPlan(MesInspection i, InspectionRequest req) {
        QmsInspectionPlan plan = planMapper.selectById(req.planId());
        if (plan == null) {
            throw new BizException("mes.error.inspectionPlanDoesNotExist");
        }
        if (plan.getInspType() != req.type()) {
            throw new BizException("mes.error.inspectionPlanNotInspectionType", plan.getName());
        }
        QmsViews.PlanMatch sampling = planService.sampling(plan, req.inspectQty());
        Map<Long, QmsInspectionPlanItem> planItems = planService.items(plan.getId()).stream()
                .collect(Collectors.toMap(QmsInspectionPlanItem::getId, Function.identity()));
        List<InspectionItemRequest> reqs = req.items() == null ? List.of() : req.items();
        if (reqs.size() != planItems.size() || reqs.stream().anyMatch(r -> !planItems.containsKey(r.planItemId()))) {
            throw new BizException("mes.error.enterResultsEachItemInspectionPlan");
        }
        int sample = sampling.sampleQty().intValue();
        List<QmsInspectionItem> items = new ArrayList<>();
        int defects = 0;
        boolean criticalFail = false;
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
                int count = r.defectCount() == null ? 0 : r.defectCount();
                if (count > sample) {
                    throw new BizException("mes.error.defectCountCannotExceedSampleQuantity", p.getName(), sample);
                }
                item.setDefectCount(count);
            }
            item.setResult(item.getDefectCount() > 0 ? QcResult.FAIL : QcResult.PASS);
            defects += item.getDefectCount();
            criticalFail |= item.getDefectCount() > 0 && Integer.valueOf(1).equals(p.getCritical());
            items.add(item);
        }
        i.setPlanId(plan.getId());
        i.setSampleCode(sampling.sampleCode());
        i.setAcceptQty(sampling.acceptQty());
        i.setRejectQty(sampling.rejectQty());
        i.setSampleQty(sampling.sampleQty());
        // 不合格数按样本计，不超过抽样数量
        i.setDefectQty(BigDecimal.valueOf(Math.min(defects, sample)));
        i.setResult(criticalFail || defects >= sampling.rejectQty() ? QcResult.FAIL : QcResult.PASS);
        return items;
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
