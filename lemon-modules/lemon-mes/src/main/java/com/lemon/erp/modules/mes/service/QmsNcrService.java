package com.lemon.erp.modules.mes.service;

import org.springframework.transaction.annotation.Isolation;
import com.lemon.erp.modules.wms.model.StockOutType;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.dict.DictLookup;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.mes.dto.QmsRequests;
import com.lemon.erp.modules.mes.dto.ServiceTicketRef;
import com.lemon.erp.modules.mes.dto.WorkOrderRequest;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrLineMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.Disposition;
import com.lemon.erp.modules.mes.model.NcrSource;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.wms.dto.StockDocItemRequest;
import com.lemon.erp.modules.wms.dto.StockDocRequest;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsStockDoc;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.WmsConstants;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.StockHoldService;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import com.lemon.erp.modules.wms.service.WmsStockDocService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 不合格品处理（MRB）：检验不合格时自动生成，也可手工登记（生产发现、客诉）。
 * 评审选择处置方式和责任方后提交，启用「不合格品处置」审批时审批通过后执行，否则立即执行：
 * <ul>
 *     <li>让步接收：来料放行冻结库存</li>
 *     <li>报废：来料放行冻结库存并生成报废出库单（草稿，仓库确认）</li>
 *     <li>返工：产品已入库的按工单产品生成返工工单（草稿），还没有入库的在原工单内返工、返工后重新检验</li>
 *     <li>出货检验不合格的已冻结拣出的库存：让步、挑选合格的放行，报废同来料，返工放行后生成返工工单领出</li>
 *     <li>退货：来料保持冻结，通知采购办理采购退货；工序委外收回检验的，退回加工商重做</li>
 *     <li>挑选：待挑选，录入结果后合格的放行，不合格的退回待评审继续处置</li>
 * </ul>
 * 一张处理单可以按数量拆成多种处置（{@link QmsNcrLine}），部分处置时只放行相应数量的冻结库存
 */
@Service
@RequiredArgsConstructor
public class QmsNcrService {

    /** 不合格品处理单号的编码规则标识 */
    public static final String DOC_NO = "NC";
    /** 不合格品处置审批的流程标识 */
    public static final String PROCESS_KEY = "qms_ncr";
    static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, PROCESS_KEY + ":");

    private final QmsNcrMapper ncrMapper;
    private final QmsNcrLineMapper lineMapper;
    private final MesWorkOrderMapper workOrderMapper;
    private final WmsMaterialService materialService;
    private final StockHoldService holdService;
    private final WmsStockDocService stockDocService;
    private final DocNoService docNoService;
    private final ApprovalSupport approvalSupport;
    private final MessageSender messageSender;
    private final MesWorkOrderService workOrderService;
    private final MesOpOutsourceService outsourceService;
    private final OqcCoverageService oqcService;
    private final MesShipmentInspection shipmentInspection;
    private final DictLookup dictLookup;

    public PageResult<QmsNcr> page(long current, long size, NcrStatus status, String keyword) {
        Page<QmsNcr> page = Page.of(current, size);
        ncrMapper.selectPageList(page, status, keyword);
        fillLines(page.getRecords());
        return PageResult.of(page);
    }

    public QmsNcr detail(Long id) {
        QmsNcr ncr = id == null ? null : ncrMapper.selectDetail(id);
        if (ncr == null) {
            throw new BizException("mes.error.nonconformanceReportDoesNotExist");
        }
        fillLines(List.of(ncr));
        if (ncr.getStatus() == NcrStatus.SORTING && ncr.getInspType() == QcType.OQC) {
            ncr.setSortSerials(oqcService.sortSerials(ncr.getInspectionId()));
        }
        return ncr;
    }

    /**
     * 检验不合格确认时生成
     *
     * @param qty 需要处置的数量，按实际存在的产品计算
     */
    @Transactional
    public Long createFromInspection(MesInspection i, BigDecimal qty) {
        QmsNcr ncr = newNcr(NcrSource.INSPECTION, i.getMaterialId(), i.getBatchNo(), qty);
        ncr.setInspectionId(i.getId());
        ncr.setSupplierId(i.getSupplierId());
        ncr.setWoId(i.getWoId());
        ncr.setSourceNo(i.getSourceNo());
        ncr.setDefectType(i.getDefectType());
        ncr.setDescription(StringUtils.hasText(i.getDefectDesc()) ? i.getDefectDesc() : "检验单 " + i.getInspNo() + " 判定不合格"); // i18n-ignore
        if (Decimals.positive(i.getUnfrozenQty())) {
            ncr.setDescription(ncr.getDescription() + "；另有 " + plain(i.getUnfrozenQty()) + " 没有冻结，请核对库存并重新拣货"); // i18n-ignore
        }
        ncrMapper.insert(ncr);
        messageSender.sendToPermission("qms:ncr:edit", MessageSender.Message.of(MessageCategory.ALERT, "待评审的不合格品：" + ncr.getNcrNo(), // i18n-ignore
                "检验单 " + i.getInspNo() + " 不合格，请评审处置", "/qms/ncr")); // i18n-ignore
        return ncr.getId();
    }

    /** 手工登记 */
    @Transactional
    public Long create(QmsRequests.Ncr req) {
        return create(req, null);
    }

    /** 服务工单（客户投诉）转入，通知质量人员评审 */
    @Transactional
    public Long createFromTicket(ServiceTicketRef ticket, QmsRequests.Ncr req) {
        Long id = create(req, ticket);
        QmsNcr ncr = ncrMapper.selectById(id);
        messageSender.sendToPermission("qms:ncr:edit", MessageSender.Message.of(MessageCategory.ALERT, "客户投诉待评审：" + ncr.getNcrNo(), // i18n-ignore
                "服务工单 " + ticket.ticketNo() + "：" + ncr.getDescription(), "/qms/ncr")); // i18n-ignore
        return id;
    }

    /** 服务工单转入的处理单 */
    public List<QmsNcr> byTicket(Long ticketId) {
        return ncrMapper.selectByTicket(ticketId);
    }

    private Long create(QmsRequests.Ncr req, ServiceTicketRef ticket) {
        // 检验来源的处理单只由检验不合格自动生成（且不能删除，误判只能取消），不能手工登记
        if (req.source() == NcrSource.INSPECTION) {
            throw new BizException("mes.error.ncrInspectionSourceNotManual");
        }
        materialService.get(req.materialId());
        QmsNcr ncr = newNcr(req.source(), req.materialId(), req.batchNo(), req.qty());
        ncr.setSupplierId(req.supplierId());
        if (StringUtils.hasText(req.woNo())) {
            MesWorkOrder wo = workOrderMapper.selectOne(Wrappers.<MesWorkOrder>lambdaQuery().eq(MesWorkOrder::getWoNo, req.woNo().trim()));
            if (wo == null) {
                throw new BizException("mes.error.workOrderDoesNotExist", req.woNo());
            }
            // 工单产品的不合格数量不超过工单数量
            BigDecimal max = wo.getQty().max(Decimals.nz(wo.getFinishedQty()));
            if (wo.getMaterialId().equals(req.materialId()) && req.qty().compareTo(max) > 0) {
                throw new BizException("mes.error.ncrQtyExceedsWorkOrder", wo.getWoNo(), plain(max));
            }
            ncr.setWoId(wo.getId());
            ncr.setSourceNo(wo.getWoNo());
        }
        ncr.setDefectType(req.defectType());
        ncr.setDescription(req.description());
        if (ticket != null) {
            ncr.setTicketId(ticket.id());
            ncr.setTicketNo(ticket.ticketNo());
        }
        ncrMapper.insert(ncr);
        return ncr.getId();
    }

    /**
     * 提交评审处置：启用审批时进入审批，审批通过后执行处置；否则立即执行。处置明细的合计须等于待处置数量
     *
     * @return 是否进入审批
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean review(Long id, QmsRequests.NcrReview req) {
        boolean withdraw = destructive(req.disposition()) || (req.lines() != null && req.lines().stream().anyMatch(l -> destructive(l.disposition())));
        List<String> deliveries = lock(id, withdraw);
        QmsNcr ncr = requireStatus(id, NcrStatus.OPEN, "mes.label.review");
        List<QmsNcrLine> lines = toLines(ncr, req);
        dictLookup.check("qms_responsibility", req.responsibility(), "mes.label.responsibility");
        // 上次评审被拒绝、撤回时留下的未执行明细由本次的替换
        lineMapper.delete(Wrappers.<QmsNcrLine>lambdaQuery().eq(QmsNcrLine::getNcrId, id).eq(QmsNcrLine::getExecuted, 0));
        lineMapper.insertBatch(lines);
        Disposition main = lines.stream().max(Comparator.comparing(QmsNcrLine::getQty)).orElseThrow().getDisposition();
        ncrMapper.update(Wrappers.<QmsNcr>lambdaUpdate()
                .set(QmsNcr::getDisposition, main)
                .set(QmsNcr::getResponsibility, req.responsibility())
                .set(QmsNcr::getReviewOpinion, req.reviewOpinion())
                .eq(QmsNcr::getId, id));
        return approvalSupport.submit(FLOW, id, Map.of(
                        "qty", ncr.getPendingQty().doubleValue(),
                        "disposition", main.name(),
                        "scrapQty", qtyOf(lines, Disposition.SCRAP),
                        "concessionQty", qtyOf(lines, Disposition.CONCESSION),
                        "responsibility", req.responsibility(),
                        "ncrNo", ncr.getNcrNo()),
                () -> execute(ncr, NcrStatus.OPEN, deliveries),
                () -> transit(id, NcrStatus.OPEN, NcrStatus.APPROVING),
                instanceId -> ncrMapper.update(Wrappers.<QmsNcr>lambdaUpdate().set(QmsNcr::getFlowInstanceId, instanceId).eq(QmsNcr::getId, id)));
    }

    /** 录入挑选结果：合格的放行（来料解冻，成品计入可完工入库数量），不合格的退回待评审，按剩余数量继续处置 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void sortResult(Long id, BigDecimal goodQty, String goodSerialNos) {
        lock(id);
        QmsNcr ncr = requireStatus(id, NcrStatus.SORTING, "mes.label.sortResult");
        QmsNcrLine line = ncr.getLines().stream().filter(l -> !l.done()).findFirst().orElseThrow();
        if (goodQty.compareTo(line.getQty()) > 0) {
            throw new BizException("mes.error.sortGoodExceedsQty", plain(line.getQty()));
        }
        List<String> serials = WmsConstants.splitSerials(goodSerialNos);
        Set<String> selected = Set.copyOf(serials);
        if (StringUtils.hasText(goodSerialNos) && (ncr.getInspType() != QcType.OQC || selected.size() != serials.size()
                || selected.isEmpty() || goodQty.compareTo(BigDecimal.valueOf(selected.size())) != 0)) {
            throw new BizException("mes.error.oqcSortSerials");
        }
        superseded(ncr);
        BigDecimal bad = line.getQty().subtract(goodQty);
        line.setGoodQty(goodQty);
        String note = "挑选：合格 " + plain(goodQty) + "，不合格 " + plain(bad); // i18n-ignore
        if (held(ncr) && goodQty.signum() > 0) {
            note += "，" + releaseIncoming(ncr, goodQty, "挑选合格", selected); // i18n-ignore
        } else if (ncr.getOutsourceLogId() != null && goodQty.signum() > 0) {
            outsourceService.acceptChecked(ncr.getOutsourceLogId(), goodQty, LocalDate.now());
        }
        finishLine(line, note);
        changeStatus(ncr, NcrStatus.SORTING, bad.signum() > 0 ? NcrStatus.OPEN : NcrStatus.DONE);
        refreshShipmentTasks(ncr);
    }

    /** 审批结束：通过 → 执行处置；拒绝、撤回 → 退回待评审 */
    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> {
            // 审批和提交可能相隔很久，必须在实际执行时重新取得通知范围。
            List<String> deliveries = lock(id, approved);
            QmsNcr ncr = ncrMapper.selectDetail(id);
            if (ncr == null || ncr.getStatus() != NcrStatus.APPROVING) {
                return;
            }
            if (approved) {
                fillLines(List.of(ncr));
                execute(ncr, NcrStatus.APPROVING, deliveries);
            } else {
                transit(id, NcrStatus.APPROVING, NcrStatus.OPEN);
            }
        });
    }

    /** 取消：只有待评审的可以取消（误登记） */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(Long id) {
        lock(id);
        QmsNcr ncr = requireStatus(id, NcrStatus.OPEN, "mes.label.cancel");
        checkNotExecuted(ncr);
        if (ncr.getOutsourceLogId() != null) {
            throw new BizException("mes.error.outsourceNcrCannotCancel");
        }
        if (ncr.getInspType() == QcType.OQC) {
            // 误判：放行冻结的库存，没有复检合格的重新检验后才能出库
            oqcService.cancelled(ncr.getInspectionId(), ncr.getSourceNo(), ncr.getMaterialId());
            releaseHolds(ncr, ncr.getPendingQty(), "取消 " + ncr.getNcrNo(), Set.of()); // i18n-ignore
        }
        transit(id, NcrStatus.OPEN, NcrStatus.CANCELLED);
        refreshShipmentTasks(ncr);
    }

    /** 删除：只有手工登记、待评审或已取消的 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        lock(id);
        QmsNcr ncr = detail(id);
        if (ncr.getSource() == NcrSource.INSPECTION) {
            throw new BizException("mes.error.ncrsGeneratedFailedInspectionsCannotDeleted");
        }
        if (ncr.getStatus() != NcrStatus.OPEN && ncr.getStatus() != NcrStatus.CANCELLED) {
            throw new BizException("mes.error.ncrsSubmittedReviewCannotDeleted");
        }
        checkNotExecuted(ncr);
        lineMapper.delete(Wrappers.<QmsNcrLine>lambdaQuery().eq(QmsNcrLine::getNcrId, id));
        ncrMapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 内部

    private static boolean destructive(Disposition disposition) {
        return disposition == Disposition.SCRAP || disposition == Disposition.REWORK;
    }

    private void lock(Long id) {
        lock(id, false);
    }

    /** 先锁定来源工单、发货通知，再锁定处理单。可能涉及跨单撤销的先按全局顺序锁齐通知，不能先锁原单 */
    private List<String> lock(Long id, boolean mayWithdraw) {
        List<String> deliveries = List.of();
        QmsNcr ncr = id == null ? null : (mayWithdraw ? ncrMapper.selectDetail(id) : ncrMapper.selectById(id));
        if (ncr != null) {
            if (ncr.getWoId() != null) {
                workOrderMapper.lock(ncr.getWoId());
            } else if (ncr.getInspectionId() != null && ncr.getSourceNo() != null) {
                if (mayWithdraw && ncr.getInspType() == QcType.OQC && materialService.get(ncr.getMaterialId()).isSerialManaged()) {
                    deliveries = oqcService.lockDisposition(ncr.getSourceNo(), ncr.getMaterialId());
                } else {
                    oqcService.lock(List.of(ncr.getSourceNo()));
                }
            }
            ncrMapper.selectForUpdate(id);
        }
        return deliveries;
    }

    private QmsNcr newNcr(NcrSource source, Long materialId, String batchNo, BigDecimal qty) {
        QmsNcr ncr = new QmsNcr();
        ncr.setNcrNo(docNoService.next(DOC_NO));
        ncr.setSource(source);
        ncr.setMaterialId(materialId);
        ncr.setBatchNo(StringUtils.hasText(batchNo) ? batchNo.trim() : null);
        ncr.setQty(qty);
        ncr.setStatus(NcrStatus.OPEN);
        ncr.setCreateBy(SecurityUtils.getUserIdOrNull());
        return ncr;
    }

    private static boolean incoming(QmsNcr ncr) {
        return ncr.getSupplierId() != null && ncr.getSourceNo() != null && ncr.getWoId() == null;
    }

    /** 有冻结库存的：来料、出货检验不合格 */
    private static boolean held(QmsNcr ncr) {
        return incoming(ncr) || ncr.getInspType() == QcType.OQC;
    }

    /** 已经执行过部分处置（挑选后重新评审）的不能取消、删除 */
    private static void checkNotExecuted(QmsNcr ncr) {
        if (ncr.getLines().stream().anyMatch(QmsNcrLine::done)) {
            throw new BizException("mes.error.ncrPartlyExecuted");
        }
    }

    private void fillLines(List<QmsNcr> list) {
        if (list.isEmpty()) {
            return;
        }
        Map<Long, List<QmsNcrLine>> byNcr = lineMapper.selectByNcrs(list.stream().map(QmsNcr::getId).toList()).stream()
                .collect(Collectors.groupingBy(QmsNcrLine::getNcrId));
        for (QmsNcr n : list) {
            n.setLines(byNcr.getOrDefault(n.getId(), List.of()));
            n.setPendingQty(n.getQty().subtract(Decimals.sum(n.getLines(), QmsNcrLine::settledQty)));
        }
    }

    private List<QmsNcrLine> toLines(QmsNcr ncr, QmsRequests.NcrReview req) {
        List<QmsRequests.NcrLine> reqs = req.lines();
        if (reqs == null || reqs.isEmpty()) {
            if (req.disposition() == null) {
                throw new BizException("mes.valid.selectDisposition");
            }
            reqs = List.of(new QmsRequests.NcrLine(req.disposition(), ncr.getPendingQty(), false, req.reworkWarehouseId()));
        }
        if (reqs.stream().map(QmsRequests.NcrLine::disposition).distinct().count() < reqs.size()) {
            throw new BizException("mes.error.dispositionDuplicated");
        }
        BigDecimal total = Decimals.sum(reqs, QmsRequests.NcrLine::qty);
        if (total.compareTo(ncr.getPendingQty()) != 0) {
            throw new BizException("mes.error.dispositionQtyNotMatch", plain(total), plain(ncr.getPendingQty()));
        }
        return reqs.stream().map(r -> {
            boolean inPlace = r.disposition() == Disposition.REWORK && Boolean.TRUE.equals(r.reworkInPlace());
            checkDisposition(ncr, r, inPlace);
            QmsNcrLine line = new QmsNcrLine();
            line.setNcrId(ncr.getId());
            line.setDisposition(r.disposition());
            line.setQty(r.qty());
            line.setReworkInPlace(inPlace ? 1 : 0);
            line.setReworkWarehouseId(r.disposition() == Disposition.REWORK && !inPlace ? r.reworkWarehouseId() : null);
            return line;
        }).toList();
    }

    private void checkDisposition(QmsNcr ncr, QmsRequests.NcrLine line, boolean inPlace) {
        if (line.disposition() == Disposition.REWORK) {
            if (ncr.getOutsourceLogId() != null) {
                throw new BizException("mes.error.outsourceNcrNoRework");
            }
            if (ncr.getWoId() == null && ncr.getInspType() != QcType.OQC) {
                throw new BizException("mes.error.reworkOnlyAppliesNonconformingProductsWork");
            }
            if (inPlace && (ncr.getWoStatus() == null || !ncr.getWoStatus().isExecutable())) {
                throw new BizException("mes.error.reworkInPlaceWorkOrderEnded");
            }
            if (!inPlace && line.reworkWarehouseId() == null) {
                throw new BizException("mes.error.selectCompletionWarehouseReworkOrder");
            }
        }
        if (line.disposition() == Disposition.RETURN && !incoming(ncr) && ncr.getOutsourceLogId() == null) {
            throw new BizException("mes.error.returnOnlyAppliesNonconformingIncomingMaterials");
        }
    }

    /** 执行评审的各项处置；有挑选时等待录入挑选结果，否则标记已处置 */
    private void execute(QmsNcr ncr, NcrStatus from, List<String> deliveries) {
        List<QmsNcrLine> lines = lineMapper.selectByNcrs(List.of(ncr.getId())).stream().filter(l -> !l.done()).toList();
        superseded(ncr);
        Set<String> withdrawn = new HashSet<>();
        boolean sorting = false;
        for (QmsNcrLine line : lines) {
            if (line.getDisposition() == Disposition.SORT) {
                sorting = true;
            } else {
                finishLine(line, dispose(ncr, line, withdrawn));
            }
        }
        changeStatus(ncr, from, sorting ? NcrStatus.SORTING : NcrStatus.DONE);
        if (ncr.getInspType() == QcType.OQC && ncr.getSourceNo() != null) {
            Set<String> affected = oqcService.withdraw(ncr.getMaterialId(), withdrawn, deliveries);
            affected.add(ncr.getSourceNo());
            affected.forEach(shipmentInspection::refreshTasks);
        }
    }

    /** 出货检验：处置、取消后台账变化，重新核算发货通知的检验任务 */
    private void refreshShipmentTasks(QmsNcr ncr) {
        if (ncr.getInspType() == QcType.OQC && ncr.getSourceNo() != null) {
            shipmentInspection.refreshTasks(ncr.getSourceNo());
        }
    }

    /** 出货检验：处置结果取代之后复检合格的数量，同一批产品不重复放行 */
    private void superseded(QmsNcr ncr) {
        if (ncr.getInspType() == QcType.OQC && ncr.getSourceNo() != null) {
            oqcService.disposing(ncr.getInspectionId(), ncr.getSourceNo(), ncr.getMaterialId());
        }
    }

    /** @return 执行结果说明 */
    private String dispose(QmsNcr ncr, QmsNcrLine line, Set<String> withdrawn) {
        if (ncr.getOutsourceLogId() != null) {
            return disposeOutsource(ncr.getOutsourceLogId(), line);
        }
        return switch (line.getDisposition()) {
            case CONCESSION -> held(ncr) ? releaseIncoming(ncr, line.getQty(), "让步接收", Set.of()) : "让步接收"; // i18n-ignore
            case SCRAP -> held(ncr) ? scrapIncoming(ncr, line.getQty(), withdrawn) : "已判定报废"; // i18n-ignore
            case REWORK -> rework(ncr, line, withdrawn);
            case RETURN -> {
                WmsMaterial m = materialService.get(ncr.getMaterialId());
                messageSender.sendToPermission("scm:purchaseReturn:add", MessageSender.Message.of(MessageCategory.ALERT,
                        "不合格品退货：" + m.getCode() + " " + m.getName(), // i18n-ignore
                        "采购入库单 " + ncr.getSourceNo() + " 的 " + m.getName() + " 评审退货 " + plain(line.getQty()) + "（" + ncr.getNcrNo() + "），请办理采购退货", // i18n-ignore
                        "/scm/purchase-return"));
                yield "冻结库存保持冻结，已通知采购办理退货"; // i18n-ignore
            }
            case SORT -> throw new IllegalStateException("SORT");
        };
    }

    /** 工序委外收回检验不合格：处置结果计入委外单 */
    private String disposeOutsource(Long logId, QmsNcrLine line) {
        return switch (line.getDisposition()) {
            case CONCESSION -> {
                outsourceService.acceptChecked(logId, line.getQty(), LocalDate.now());
                yield "让步接收，计入工序合格数"; // i18n-ignore
            }
            case SCRAP -> {
                outsourceService.scrapChecked(logId, line.getQty(), LocalDate.now());
                yield "报废，计入工序报废数"; // i18n-ignore
            }
            case RETURN -> {
                outsourceService.redoChecked(logId, line.getQty());
                yield "退回加工商重做"; // i18n-ignore
            }
            case REWORK, SORT -> throw new IllegalStateException(line.getDisposition().name());
        };
    }

    private void finishLine(QmsNcrLine line, String note) {
        line.setResultNote(truncate(note));
        lineMapper.update(Wrappers.<QmsNcrLine>lambdaUpdate()
                .set(QmsNcrLine::getExecuted, 1)
                .set(QmsNcrLine::getGoodQty, line.getGoodQty())
                .set(QmsNcrLine::getReworkWoId, line.getReworkWoId())
                .set(QmsNcrLine::getResultNote, line.getResultNote())
                .set(QmsNcrLine::getUpdateTime, LocalDateTime.now())
                .eq(QmsNcrLine::getId, line.getId()));
    }

    /** 更新状态和处理单上的结果摘要（全部已执行明细的说明） */
    private void changeStatus(QmsNcr ncr, NcrStatus from, NcrStatus to) {
        List<QmsNcrLine> done = lineMapper.selectByNcrs(List.of(ncr.getId())).stream().filter(QmsNcrLine::done).toList();
        String note = truncate(done.stream().map(QmsNcrLine::getResultNote).filter(StringUtils::hasText).collect(Collectors.joining("；")));
        Long reworkWoId = done.stream().map(QmsNcrLine::getReworkWoId).filter(Objects::nonNull).reduce((x, y) -> y).orElse(null);
        if (!StatusTransitions.tryChange(ncrMapper, QmsNcr::getId, ncr.getId(), QmsNcr::getStatus, from, to,
                w -> w.set(QmsNcr::getResultNote, note)
                        .set(QmsNcr::getReworkWoId, reworkWoId)
                        .set(QmsNcr::getUpdateTime, LocalDateTime.now())
                        .set(to == NcrStatus.DONE, QmsNcr::getDoneTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.ncrStatusHasChangedRefreshTry");
        }
    }

    /**
     * 放行冻结库存。来料按入库单冻结，处置的是全部不合格数量时全部放行，否则按数量放行；
     * 出货检验按检验单冻结，同一发货通知、物料、批次可能有多张，只放行本处理单的检验单冻结的数量
     */
    private List<HoldLine> releaseHolds(QmsNcr ncr, BigDecimal qty, String remark, Set<String> selected) {
        if (ncr.getInspType() == QcType.OQC) {
            List<HoldLine> positions = selected.isEmpty() ? List.of() : oqcService.selected(ncr.getInspectionId(), ncr.getSourceNo(), qty, selected);
            List<HoldLine> released = holdService.releaseBySource(ncr.getSourceNo(), ncr.getMaterialId(), ncr.getBatchNo(), ncr.getInspNo(), qty, remark, positions);
            BigDecimal actual = Decimals.sum(released, HoldLine::qty);
            if (actual.compareTo(qty) != 0) {
                // 处置数量必须与实际冻结的库存一致，不能短量结清
                throw new BizException("mes.error.ncrHoldInsufficient", ncr.getNcrNo(), plain(actual), plain(qty));
            }
            return released;
        }
        return holdService.releaseBySource(ncr.getSourceNo(), ncr.getMaterialId(), ncr.getBatchNo(), null,
                qty.compareTo(ncr.getQty()) == 0 ? null : qty, remark);
    }

    /** 报废和返工解除的是库存冻结，需要在结转时收集实际撤销放行的实物 */
    private List<HoldLine> releaseRejected(QmsNcr ncr, BigDecimal qty, String remark, Set<String> withdrawn) {
        List<HoldLine> released = releaseHolds(ncr, qty, remark, Set.of());
        if (ncr.getInspType() == QcType.OQC) {
            withdrawn.addAll(oqcService.disposed(ncr.getInspectionId(), ncr.getSourceNo(), released, false, Set.of()));
        }
        return released;
    }

    private String releaseIncoming(QmsNcr ncr, BigDecimal qty, String action, Set<String> selected) {
        List<HoldLine> released = releaseHolds(ncr, qty, action + " " + ncr.getNcrNo(), selected);
        if (ncr.getInspType() == QcType.OQC) {
            oqcService.disposed(ncr.getInspectionId(), ncr.getSourceNo(), released, true, selected);
        }
        return released.isEmpty() ? action + "（没有冻结库存）" // i18n-ignore
                : action + "，已放行冻结库存 " + plain(Decimals.sum(released, HoldLine::qty)); // i18n-ignore
    }

    /** 来料报废：放行冻结库存后生成报废出库单草稿（序列号物料需在出库单中补填序列号） */
    private String scrapIncoming(QmsNcr ncr, BigDecimal qty, Set<String> withdrawn) {
        List<HoldLine> released = releaseRejected(ncr, qty, "报废 " + ncr.getNcrNo(), withdrawn); // i18n-ignore
        if (released.isEmpty()) {
            return "报废（没有冻结库存）"; // i18n-ignore
        }
        WmsMaterial m = materialService.get(ncr.getMaterialId());
        if (m.isSerialManaged()) {
            return "已放行冻结库存，序列号物料请手工办理报废出库"; // i18n-ignore
        }
        Map<Long, List<HoldLine>> byWarehouse = released.stream().collect(Collectors.groupingBy(HoldLine::warehouseId));
        StringBuilder docs = new StringBuilder();
        for (Map.Entry<Long, List<HoldLine>> e : byWarehouse.entrySet()) {
            List<StockDocItemRequest> items = e.getValue().stream()
                    .map(h -> new StockDocItemRequest(h.materialId(), h.locationId(), null, h.batchNo(), null, null,
                            h.qty(), null, ncr.getNcrNo()))
                    .toList();
            Long docId = stockDocService.create(StockBizType.OUT, new StockDocRequest(StockOutType.SCRAP, e.getKey(), null, LocalDate.now(),
                    "不合格品报废 " + ncr.getNcrNo(), items)); // i18n-ignore
            WmsStockDoc doc = stockDocService.detail(StockBizType.OUT, docId);
            docs.append(docs.isEmpty() ? "" : "、").append(doc.getDocNo());
        }
        return "已放行冻结库存，报废出库单 " + docs + "（草稿，请仓库确认）"; // i18n-ignore
    }

    private String rework(QmsNcr ncr, QmsNcrLine line, Set<String> withdrawn) {
        if (Integer.valueOf(1).equals(line.getReworkInPlace())) {
            return "在原工单内返工，返工后重新检验"; // i18n-ignore
        }
        if (line.getReworkWarehouseId() == null) {
            throw new BizException("mes.error.approvedWithoutReworkReceivingWarehouseReview");
        }
        if (ncr.getInspType() == QcType.OQC) {
            // 冻结的库存放行后由返工工单领出
            releaseRejected(ncr, line.getQty(), "返工 " + ncr.getNcrNo(), withdrawn); // i18n-ignore
        }
        line.setReworkWoId(workOrderService.createReworkOfNcr(new WorkOrderRequest(ncr.getMaterialId(), null, line.getQty(), LocalDate.now(),
                null, line.getReworkWarehouseId(), "不合格品返工 " + ncr.getNcrNo()), ncr.getWoId())); // i18n-ignore
        return "已生成返工工单（草稿）"; // i18n-ignore
    }

    private static double qtyOf(List<QmsNcrLine> lines, Disposition disposition) {
        return lines.stream().filter(l -> l.getDisposition() == disposition).mapToDouble(l -> l.getQty().doubleValue()).sum();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String truncate(String text) {
        return text.length() > 255 ? text.substring(0, 255) : text;
    }

    /** 状态变更（校验原状态），同时更新修改时间 */
    private void transit(Long id, NcrStatus from, NcrStatus to) {
        if (!StatusTransitions.tryChange(ncrMapper, QmsNcr::getId, id, QmsNcr::getStatus, from, to,
                w -> w.set(QmsNcr::getUpdateTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.ncrStatusHasChangedRefreshTry");
        }
    }

    private QmsNcr requireStatus(Long id, NcrStatus status, String action) {
        QmsNcr ncr = detail(id);
        if (ncr.getStatus() != status) {
            throw new BizException("mes.error.currentNcrStatusDoesNotAllow", Messages.get(action));
        }
        return ncr;
    }
}
