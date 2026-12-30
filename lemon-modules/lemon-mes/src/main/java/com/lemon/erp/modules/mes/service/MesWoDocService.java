package com.lemon.erp.modules.mes.service;

import org.springframework.transaction.annotation.Isolation;
import java.util.ArrayList;
import java.time.LocalDate;
import com.lemon.erp.modules.mes.dto.BackflushLine;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.mes.dto.WoDocItemRequest;
import com.lemon.erp.modules.mes.dto.WoDocRequest;
import com.lemon.erp.modules.mes.dto.WoFinishCheckView;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.entity.MesWoDoc;
import com.lemon.erp.modules.mes.entity.MesWoDocItem;
import com.lemon.erp.modules.mes.entity.MesWoMaterial;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.mapper.MesWoDocItemMapper;
import com.lemon.erp.modules.mes.mapper.MesWoDocMapper;
import com.lemon.erp.modules.mes.mapper.MesWoMaterialMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.model.FinishKitCheck;
import com.lemon.erp.modules.mes.model.WoDocKind;
import com.lemon.erp.modules.mes.model.WorkOrderType;
import com.lemon.erp.modules.wms.dto.StockDocItemRequest;
import com.lemon.erp.modules.wms.dto.StockDocRequest;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsStockDoc;
import com.lemon.erp.modules.wms.model.WarehouseType;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import com.lemon.erp.modules.wms.service.WmsStockDocService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.wms.model.WmsConstants.NO_BATCH;
import static com.lemon.erp.modules.wms.model.WmsConstants.batchOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.joinSerials;
import static com.lemon.erp.modules.wms.model.WmsConstants.locationOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.splitSerials;

/**
 * 工单领料 / 退料 / 完工入库 / 补料：保存即生成并确认仓库单据（生产领料出库、生产退料入库、生产入库），同一事务回写工单。
 * <ul>
 *   <li>领料、退料：物料必须是工单用料，退料不超过已领数量；
 *       累计领料不超过 需求 × (1 + 物料的允许超领比例) + 已补料，超出部分走补料申请（{@link MesSupplementService}）</li>
 *   <li>补料：补料申请审批通过后发料，不受领料上限限制，同时计入已领和已补料</li>
 *   <li>完工入库：物料为工单产品，累计不超过工单数量，满数量（或 完工 + 报工报废 达到工单数量）后工单自动完工；
 *       按业务参数校验累计完工不超过按净领料计算的齐套数量（{@link WoKitQty}）</li>
 *   <li>倒冲：完工入库时自动从倒冲仓库领用设为倒冲的用料（{@link WoBackflushService}），每个仓库生成一张领料单，库存不足不能完工；
 *       先扣料再计算完工成本，成本口径与手工领料相同</li>
 *   <li>报废入库：工单产品入不良品仓，累计不超过报工报废数；完工 + 报废达到数量而完工的工单仍可报废入库</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MesWoDocService {

    private final MesWoDocMapper docMapper;
    private final MesWoDocItemMapper itemMapper;
    private final MesWoMaterialMapper woMaterialMapper;
    private final MesWorkOrderMapper workOrderMapper;
    private final MesWorkOrderService workOrderService;
    private final MesMaterialService materialPlanService;
    private final WmsStockDocService stockDocService;
    private final WmsMaterialService materialService;
    private final DocNoService docNoService;
    private final MesWoOpMapper woOpMapper;
    private final FqcCoverageService fqcService;
    private final com.lemon.erp.modules.wms.service.WmsWarehouseService warehouseService;
    private final MesStockCosts stockCosts;
    private final PermissionService permissionService;
    private final BizRules bizRules;
    private final WoBackflushService backflushService;

    public PageResult<MesWoDoc> page(long current, long size, Long woId, WoDocKind kind) {
        if (woId != null) {
            workOrderService.getAccessible(woId);
        }
        Page<MesWoDoc> page = Page.of(current, size);
        docMapper.selectPageList(page, woId, kind);
        hideCost(page.getRecords());
        return PageResult.of(page);
    }

    public MesWoDoc detail(Long id) {
        MesWoDoc doc = docMapper.selectDetail(id);
        if (doc == null) {
            throw new BizException("mes.error.documentDoesNotExist");
        }
        workOrderService.getAccessible(doc.getWoId());
        hideCost(List.of(doc));
        doc.setItems(itemMapper.selectByDocId(id));
        return doc;
    }

    /** 领料 / 退料 / 完工入库，返回新单据 ID */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(Long woId, WoDocKind kind, WoDocRequest req) {
        if (kind == WoDocKind.SUPPLEMENT) {
            throw new BizException("mes.error.submitSupplementaryIssueRequestSupplementaryIssues");
        }
        return save(woId, kind, req);
    }

    /** 补料申请发料：不受领料上限限制，计入已补料；由 {@link MesSupplementService} 校验申请数量 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MesWoDoc issueSupplement(Long woId, WoDocRequest req) {
        return docMapper.selectById(save(woId, WoDocKind.SUPPLEMENT, req));
    }

    private Long save(Long woId, WoDocKind kind, WoDocRequest req) {
        // 先锁定工单再读取：并发的入库、报工、撤销、检验依次处理，完工上限按最新的累计数量校验
        workOrderService.lock(List.of(woId));
        // 报废入库：完工 + 报废达到数量而完工的工单，报废品还可以继续入库
        MesWorkOrder wo = kind == WoDocKind.SCRAP ? workOrderService.getScrapReceivable(woId) : workOrderService.getExecutable(woId);
        return saveLocked(wo, kind, req);
    }

    /** 已校验业务权限并锁定工单。自动领料沿用触发业务的工单，不能由外部指定 */
    private Long saveLocked(MesWorkOrder wo, WoDocKind kind, WoDocRequest req) {
        Long woId = wo.getId();
        Map<Long, WmsMaterial> materials = materialService.mapByIds(req.items().stream().map(WoDocItemRequest::materialId).toList());
        BigDecimal total = Decimals.sum(req.items(), WoDocItemRequest::qty);
        List<Long> backflushIds = List.of();

        if (kind == WoDocKind.FINISH) {
            if (req.items().stream().anyMatch(i -> !i.materialId().equals(wo.getMaterialId()))) {
                throw new BizException("mes.error.completionReceiptMaterialMustWorkOrder");
            }
            checkKit(wo, total);
            if (workOrderMapper.addFinished(woId, total) == 0) {
                BigDecimal remaining = wo.getQty().subtract(wo.getFinishedQty()).subtract(wo.getScrapQty()).max(BigDecimal.ZERO);
                throw new BizException("mes.error.completedQuantityExceedsUnfinishedQuantity", remaining.stripTrailingZeros().toPlainString());
            }
            checkFinishLimit(wo, total);
            backflushIds = backflush(workOrderMapper.selectById(woId), req.bizDate());
        } else if (kind == WoDocKind.SCRAP) {
            checkScrap(wo, req, total);
        } else {
            Map<Long, MesWoMaterial> woMaterials = woMaterialMapper.selectByWo(woId).stream()
                    .collect(Collectors.toMap(MesWoMaterial::getMaterialId, Function.identity()));
            Map<Long, MesMaterialPlan> plans = kind == WoDocKind.ISSUE ? materialPlanService.plans(materials.keySet()) : Map.of();
            // 同一物料拆成多行（多个库位 / 批次）时按合计校验上限
            Map<Long, BigDecimal> qtyByMaterial = new LinkedHashMap<>();
            req.items().forEach(i -> qtyByMaterial.merge(i.materialId(), i.qty(), BigDecimal::add));
            for (Map.Entry<Long, BigDecimal> e : qtyByMaterial.entrySet()) {
                MesWoMaterial wm = woMaterials.get(e.getKey());
                WmsMaterial m = materials.get(e.getKey());
                String name = m == null ? String.valueOf(e.getKey()) : m.getCode() + " " + m.getName();
                if (wm == null) {
                    throw new BizException("mes.error.materialNotWorkOrderMaterial", name);
                }
                switch (kind) {
                    case ISSUE -> {
                        BigDecimal rate = MesMaterialService.overIssueRate(plans.get(e.getKey()));
                        if (woMaterialMapper.addIssued(wm.getId(), e.getValue(), rate) == 0) {
                            throw new BizException(overIssueMessage(name, wm, rate));
                        }
                    }
                    case RETURN -> {
                        // 已完工、报废的返工品就是领出的原件，不能再退回
                        if (wo.getWoType() == WorkOrderType.REWORK && e.getKey().equals(wo.getMaterialId())
                                && wm.getIssuedQty().subtract(e.getValue()).compareTo(wo.getFinishedQty().add(wo.getScrapQty())) < 0) {
                            throw new BizException("mes.error.reworkReturnExceedsUnused",
                                    plain(wm.getIssuedQty().subtract(wo.getFinishedQty()).subtract(wo.getScrapQty()).max(BigDecimal.ZERO)));
                        }
                        if (woMaterialMapper.addIssued(wm.getId(), e.getValue().negate(), null) == 0) {
                            throw new BizException("mes.error.returnQuantityMaterialExceedsIssuedQuantity", name);
                        }
                    }
                    default -> woMaterialMapper.addSupplement(wm.getId(), e.getValue());
                }
            }
        }

        String docNo = docNoService.next(kind.getPrefix());
        List<MesWoDocItem> items = req.items().stream().map(r -> toItem(kind, r, materials.get(r.materialId()))).toList();
        // 实时库存成本：完工入库按标准成本或工单实际成本（净领料 + 工费），退料按该工单的领料成本，
        // 报废入库按填写的成本价（如残值，需要「查看成本金额」权限），其余按当前均价
        MesStockCosts.FinishCost finishCost = kind == WoDocKind.FINISH ? stockCosts.finishCost(wo, req.bizDate(), total) : null;
        Map<Long, BigDecimal> costs = switch (kind) {
            case FINISH -> finishCost.unitCost() == null ? Map.of() : Map.of(wo.getMaterialId(), finishCost.unitCost());
            case RETURN -> stockCosts.returnUnitCosts(woId);
            case SCRAP -> scrapCosts(req);
            default -> Map.of();
        };
        StockDocRequest stockReq = new StockDocRequest(kind.getStockBizType(), req.warehouseId(), null, req.bizDate(),
                truncate(req.remark() == null ? "工单 " + wo.getWoNo() : "工单 " + wo.getWoNo() + " " + req.remark()), // i18n-ignore
                items.stream().map(i -> new StockDocItemRequest(i.getMaterialId(), i.getLocationId(), null, i.getBatchNo(),
                        i.getProductionDate(), i.getExpiryDate(), i.getQty(), i.getSerialNos(), null)
                        .withCost(costs.get(i.getMaterialId()), null)).toList());
        WmsStockDoc stockDoc = stockDocService.createConfirmed(kind.getStockKind(), stockReq, docNo);

        MesWoDoc doc = new MesWoDoc();
        doc.setDocNo(docNo);
        doc.setKind(kind);
        doc.setWoId(woId);
        doc.setWarehouseId(req.warehouseId());
        doc.setBizDate(req.bizDate());
        doc.setTotalQty(total);
        doc.setWmsDocId(stockDoc.getId());
        doc.setWmsDocNo(stockDoc.getDocNo());
        doc.setRemark(req.remark());
        doc.setCreateBy(SecurityUtils.getUserId());
        if (finishCost != null) {
            doc.setCostBasis(finishCost.basis());
            doc.setMaterialCost(finishCost.material() == null ? stockCosts.docAmount(stockDoc.getId()) : finishCost.material());
            doc.setLaborCost(finishCost.labor());
            doc.setOverheadCost(finishCost.overhead());
            doc.setOutsourceCost(finishCost.outsource());
        }
        docMapper.insert(doc);
        items.forEach(i -> i.setDocId(doc.getId()));
        itemMapper.insertBatch(items);
        if (!backflushIds.isEmpty()) {
            docMapper.update(Wrappers.<MesWoDoc>lambdaUpdate().set(MesWoDoc::getBackflushDocId, doc.getId()).in(MesWoDoc::getId, backflushIds));
        }
        if (kind == WoDocKind.RETURN) {
            // 完工后退料：冲减已完工产品的成本
            BigDecimal[] adjust = stockCosts.afterReturn(wo);
            if (adjust != null) {
                docMapper.update(Wrappers.<MesWoDoc>lambdaUpdate().set(MesWoDoc::getMaterialCost, adjust[0])
                        .set(MesWoDoc::getStockCostAdjust, adjust[1]).eq(MesWoDoc::getId, doc.getId()));
            }
        }

        workOrderService.markStarted(woId);
        if (kind == WoDocKind.FINISH && workOrderService.markCompleted(woId)) {
            workOrderService.checkReworkEnded(woId);
        }
        return doc.getId();
    }

    /** 倒冲扣料：按累计完工数量（已含本次）生成领料单，每个仓库一张，返回单据 ID */
    private List<Long> backflush(MesWorkOrder current, LocalDate bizDate) {
        List<Long> ids = new ArrayList<>();
        backflushService.pick(current, current.getFinishedQty()).forEach((warehouseId, items) ->
                ids.add(saveLocked(current, WoDocKind.ISSUE, new WoDocRequest(warehouseId, bizDate, "完工倒冲", items)))); // i18n-ignore
        return ids;
    }

    /** 提前关闭也要补扣已报废产品的用料，未生产部分不计入消耗 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void close(Long woId) {
        MesWorkOrder wo = workOrderService.lockForClose(woId);
        if (backflushService.needsClosePick(wo)) {
            backflush(wo, LocalDate.now());
        }
        workOrderService.closeLocked(woId);
    }

    /** 补报报废、改量或委外结清触发完工。只有成功转入完工的事务补扣差额，再将新增成本结转到已完工产品 */
    void completeIfDone(Long woId, LocalDate bizDate) {
        if (workOrderService.markCompleted(woId)) {
            backflush(workOrderMapper.selectById(woId), bizDate);
            workOrderService.checkReworkEnded(woId);
            workOrderService.applyCompletionCost(woId);
        }
    }

    /** 本次完工 qty 时会自动扣的料和倒冲仓库的可用数量（完工入库表单预览） */
    public List<BackflushLine> backflushPreview(Long woId, BigDecimal qty) {
        MesWorkOrder wo = workOrderService.getAccessible(woId);
        return backflushService.lines(wo, wo.getFinishedQty().add(Decimals.nz(qty).max(BigDecimal.ZERO)));
    }

    /** 完工入库的领料校验：可完工的齐套数量（按净领料计算）与校验方式 */
    public WoFinishCheckView finishCheck(Long woId) {
        MesWorkOrder wo = workOrderService.getAccessible(woId);
        List<MesWoMaterial> materials = woMaterialMapper.selectByWo(woId);
        WoKitQty.Result kit = kitQty(materials);
        MesWoMaterial limit = kit.limitMaterial() == null ? null
                : materials.stream().filter(m -> m.getMaterialId().equals(kit.limitMaterial())).findFirst().orElse(null);
        return new WoFinishCheckView(kitCheckMode(), wo.getQty(), wo.getFinishedQty(), Decimals.nz(wo.getScrapQty()), kit.qty(),
                limit == null ? null : limit.getMaterialCode(), limit == null ? null : limit.getMaterialName());
    }

    private FinishKitCheck kitCheckMode() {
        return bizRules.option(MesBizRules.FINISH_KIT_CHECK, FinishKitCheck.class);
    }

    /** 工单用料按净领料能支持的齐套数量（替代料与主料合并计算），见 {@link WoKitQty}；倒冲的用料完工时才领，不参与 */
    private WoKitQty.Result kitQty(List<MesWoMaterial> all) {
        List<MesWoMaterial> materials = all.stream().filter(m -> !m.isBackflushed()).toList();
        if (materials.isEmpty()) {
            return WoKitQty.Result.UNLIMITED;
        }
        Set<Long> ids = materials.stream().map(MesWoMaterial::getMaterialId).collect(Collectors.toSet());
        Map<Long, Map<Long, BigDecimal>> subs = new HashMap<>();
        materialPlanService.substitutes(ids).forEach((main, list) -> list.stream().filter(x -> ids.contains(x.getSubstituteId()))
                .forEach(x -> subs.computeIfAbsent(main, k -> new HashMap<>()).put(x.getSubstituteId(), x.getRatio())));
        return WoKitQty.compute(materials.stream()
                .map(m -> new WoKitQty.Line(m.getMaterialId(), m.getUnitQty(), m.getIssuedQty())).toList(), subs);
    }

    /**
     * 完工入库的领料校验（业务参数 {@link MesBizRules#FINISH_KIT_CHECK}）：累计完工入库超过按净领料计算的齐套数量时，
     * 「禁止」不能入库；「提示」由界面确认后入库，这里不拦截
     */
    private void checkKit(MesWorkOrder wo, BigDecimal qty) {
        if (kitCheckMode() != FinishKitCheck.BLOCK) {
            return;
        }
        List<MesWoMaterial> materials = woMaterialMapper.selectByWo(wo.getId());
        WoKitQty.Result kit = kitQty(materials);
        if (kit.qty() == null || wo.getFinishedQty().add(qty).compareTo(kit.qty()) <= 0) {
            return;
        }
        String name = materials.stream().filter(m -> m.getMaterialId().equals(kit.limitMaterial())).findFirst()
                .map(m -> m.getMaterialCode() + " " + m.getMaterialName()).orElse("");
        throw new BizException("mes.error.finishExceedsKitQty", plain(kit.qty()), plain(wo.getFinishedQty()), name);
    }

    /** 报废入库填写的成本单价（同一产品多行时取第一行填写的），没有「查看成本金额」权限时忽略 */
    private Map<Long, BigDecimal> scrapCosts(WoDocRequest req) {
        if (!permissionService.hasPerm(WmsStockDocService.COST_PERM)) {
            return Map.of();
        }
        Map<Long, BigDecimal> map = new HashMap<>();
        req.items().stream().filter(i -> i.costPrice() != null).forEach(i -> map.putIfAbsent(i.materialId(), i.costPrice()));
        return map;
    }

    /** 没有「查看成本金额」权限时不返回成本 */
    private List<MesWoDoc> hideCost(List<MesWoDoc> docs) {
        if (!permissionService.hasPerm(WmsStockDocService.COST_PERM)) {
            docs.forEach(d -> {
                d.setMaterialCost(null);
                d.setLaborCost(null);
                d.setOverheadCost(null);
                d.setOutsourceCost(null);
                d.setStockCostAdjust(null);
            });
        }
        return docs;
    }

    /**
     * 完工入库累计数量的上限：使用了报工、或有在制品正在委外（含收回待检）的工单不超过末道工序的累计合格数；产品设置了「完工需成品检验」时不超过已确认的成品检验合格数
     */
    private void checkFinishLimit(MesWorkOrder wo, BigDecimal qty) {
        BigDecimal after = wo.getFinishedQty().add(qty);
        List<MesWoOp> ops = woOpMapper.selectByWo(wo.getId());
        if (!ops.isEmpty() && ops.stream().anyMatch(op -> op.getGoodQty().signum() > 0 || op.getScrapQty().signum() > 0
                || op.getOutsourceOpenQty().signum() > 0)) {
            MesWoOp last = ops.stream().max(Comparator.comparing(MesWoOp::getSeq)).orElseThrow();
            if (after.compareTo(last.getGoodQty()) > 0) {
                throw new BizException("mes.error.completedQuantityExceedsCumulativeGoodQuantity", last.getName(), plain(last.getGoodQty()), plain(wo.getFinishedQty()));
            }
        }
        MesMaterialPlan plan = materialPlanService.plans(Set.of(wo.getMaterialId())).get(wo.getMaterialId());
        if (plan != null && Integer.valueOf(1).equals(plan.getFqcRequired())) {
            BigDecimal passed = fqcService.releasable(wo.getId());
            if (after.compareTo(passed) > 0) {
                throw new BizException("mes.error.productRequiresFinalInspectionBeforeCompletion", plain(passed), plain(wo.getFinishedQty()));
            }
        }
    }

    /** 报废入库：工单产品入不良品仓，累计不超过各工序报工的报废数量合计 */
    private void checkScrap(MesWorkOrder wo, WoDocRequest req, BigDecimal qty) {
        if (req.items().stream().anyMatch(i -> !i.materialId().equals(wo.getMaterialId()))) {
            throw new BizException("mes.error.scrapReceiptMaterialMustWorkOrder");
        }
        if (warehouseService.get(req.warehouseId()).getType() != WarehouseType.DEFECT) {
            throw new BizException("mes.error.selectDefectiveGoodsWarehouseScrapReceipts");
        }
        BigDecimal scrapped = Decimals.sum(woOpMapper.selectByWo(wo.getId()), MesWoOp::getScrapQty);
        BigDecimal received = Decimals.sum(docMapper.selectList(Wrappers.<MesWoDoc>lambdaQuery().eq(MesWoDoc::getWoId, wo.getId())
                .eq(MesWoDoc::getKind, WoDocKind.SCRAP)), MesWoDoc::getTotalQty);
        if (received.add(qty).compareTo(scrapped) > 0) {
            throw new BizException("mes.error.scrapReceiptQuantityExceedsReportedScrap", plain(scrapped), plain(received));
        }
    }

    /** 领料上限 = 需求 × (1 + 允许超领比例) + 已补料 */
    private static String overIssueMessage(String name, MesWoMaterial wm, BigDecimal rate) {
        BigDecimal limit = wm.getRequiredQty().multiply(Decimals.HUNDRED.add(rate))
                .divide(Decimals.HUNDRED, 4, RoundingMode.HALF_UP).add(wm.getSupplementQty());
        BigDecimal left = limit.subtract(wm.getIssuedQty()).max(BigDecimal.ZERO);
        return Messages.get("mes.text.materialExceedsIssueLimitRequired", name, plain(wm.getRequiredQty()))
                + (rate.signum() > 0 ? Messages.get("mes.text.overIssueAllowance", plain(rate)) : "")
                + (wm.getSupplementQty().signum() > 0 ? Messages.get("mes.text.supplemented", plain(wm.getSupplementQty())) : "")
                + Messages.get("mes.text.issuedMostMoreIssuedSubmitSupplementary", plain(wm.getIssuedQty()), plain(left));
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String truncate(String text) {
        return text.length() > 255 ? text.substring(0, 255) : text;
    }

    /** 按物料的管理方式规范批次、序列号；生产日期、有效期仅完工入库 */
    private static MesWoDocItem toItem(WoDocKind kind, WoDocItemRequest r, WmsMaterial material) {
        MesWoDocItem item = new MesWoDocItem();
        item.setMaterialId(r.materialId());
        item.setLocationId(locationOrNone(r.locationId()));
        boolean batch = material != null && material.isBatchManaged();
        item.setBatchNo(batch ? batchOrNone(r.batchNo()) : NO_BATCH);
        if ((kind == WoDocKind.FINISH || kind == WoDocKind.SCRAP) && batch) {
            item.setProductionDate(r.productionDate());
            item.setExpiryDate(r.expiryDate());
        }
        item.setQty(r.qty());
        item.setSerialNos(material != null && material.isSerialManaged() ? joinSerials(splitSerials(r.serialNos())) : null);
        return item;
    }
}
