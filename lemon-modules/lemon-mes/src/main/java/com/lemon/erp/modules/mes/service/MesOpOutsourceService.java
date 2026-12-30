package com.lemon.erp.modules.mes.service;

import java.util.Set;
import java.util.HashSet;
import org.springframework.transaction.annotation.Isolation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.mes.dto.OpOutsourceRequests;
import com.lemon.erp.modules.mes.dto.OpOutsourceViews;
import com.lemon.erp.modules.mes.entity.MesOpOutsource;
import com.lemon.erp.modules.mes.entity.MesOpOutsourceItem;
import com.lemon.erp.modules.mes.entity.MesOpOutsourceLog;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.mapper.MesOpOutsourceItemMapper;
import com.lemon.erp.modules.mes.mapper.MesOpOutsourceLogMapper;
import com.lemon.erp.modules.mes.mapper.MesOpOutsourceMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.model.OpOutsourceMove;
import com.lemon.erp.modules.mes.model.OpOutsourceStatus;
import com.lemon.erp.modules.scm.entity.ScmSupplier;
import com.lemon.erp.modules.scm.service.ScmSupplierService;
import com.lemon.erp.modules.scm.service.ScmTaxRates;
import com.lemon.erp.modules.wms.service.DocNoService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工序委外：选择同一加工商的多张工单、多道工序开单（可接审批），分批发出、收回。
 * <ul>
 *   <li>发出：占用工序的数量（{@code mes_wo_op.outsource_open_qty}），与本厂报工共用上道工序的合格数，不能超过</li>
 *   <li>收回：合格、报废记为该工序的报工（没有工时、操作员和计件工资），下道工序可以继续；未加工退回的释放占用，可以再发</li>
 *   <li>加工费：按收回合格的数量 × 含税单价生成加工商应付单，计入工单成本；报废、待检的不付</li>
 *   <li>收回检验（工序设置）：收回的数量先待检并生成检验单，检验合格后才计入合格；不合格的按不合格品评审结果处理
 *       （让步接收 → 合格，报废 → 报废，退货 → 退回加工商重做，挑选 → 合格部分计入合格）</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MesOpOutsourceService {

    /** 工序委外单号 */
    public static final String DOC_NO = "GW";
    /** 收发单号 */
    public static final String MOVE_NO = "GS";
    public static final String PROCESS_KEY = "mes_op_outsource";
    /** 附件的业务记录类型 */
    public static final String RECORD = "mes_op_outsource";
    static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, PROCESS_KEY + ":");
    private static final int MAX_CANDIDATES = 500;

    private final MesOpOutsourceMapper orderMapper;
    private final MesOpOutsourceItemMapper itemMapper;
    private final MesOpOutsourceLogMapper logMapper;
    private final MesWoOpMapper woOpMapper;
    private final MesWorkOrderMapper workOrderMapper;
    private final MesWorkOrderService workOrderService;
    private final MesWoDocService woDocService;
    private final WoReportService reportService;
    private final MesInspectionTaskService inspectionTaskService;
    private final ScmSupplierService supplierService;
    private final ScmTaxRates taxRates;
    private final DocNoService docNoService;
    private final ApprovalSupport approvalSupport;
    private final BizPeriodGuard periodGuard;

    public PageResult<MesOpOutsource> page(long current, long size, OpOutsourceRequests.Query query) {
        Page<MesOpOutsource> page = Page.of(current, size);
        orderMapper.selectPageList(page, query, LocalDate.now());
        return PageResult.of(page);
    }

    /** 加工商在制（含收回待检） */
    public PageResult<OpOutsourceViews.AtSupplier> atSupplier(long current, long size, OpOutsourceRequests.Query query) {
        Page<OpOutsourceViews.AtSupplier> page = Page.of(current, size);
        orderMapper.selectAtSupplier(page, query, LocalDate.now());
        return PageResult.of(page);
    }

    public MesOpOutsource detail(Long id) {
        MesOpOutsource order = id == null ? null : orderMapper.selectDetail(id, LocalDate.now());
        if (order == null) {
            throw new BizException("mes.error.opOutsourceDoesNotExist");
        }
        order.setItems(itemMapper.selectByOrder(id));
        order.setLogs(logMapper.selectByOrder(id));
        if (order.getStatus() == OpOutsourceStatus.EXECUTING) {
            Map<Long, Limits> limits = limits(order.getItems().stream().map(MesOpOutsourceItem::getWoId).distinct().toList());
            order.getItems().forEach(i -> i.setSendableQty(limits.get(i.getOpId()).ready().min(i.getUnsentQty())));
        }
        return order;
    }

    /**
     * 可以委外的工序，数量 = 工序还没有做完的数量 − 其他未完成委外单已安排的数量
     *
     * @param all            包括工艺路线没有设置委外的工序
     * @param excludeOrderId 编辑委外单时排除本单
     */
    public List<OpOutsourceViews.Candidate> candidates(Long supplierId, String keyword, boolean all, Long excludeOrderId) {
        return withQty(orderMapper.selectCandidates(supplierId, keyword, all, excludeOrderId, null, MAX_CANDIDATES));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(OpOutsourceRequests.Save req) {
        lock(null, req.items());
        MesOpOutsource order = new MesOpOutsource();
        apply(order, req);
        List<MesOpOutsourceItem> items = toItems(req, null);
        order.setOrderNo(docNoService.next(DOC_NO));
        order.setStatus(OpOutsourceStatus.DRAFT);
        order.setDeptId(SecurityUtils.getLoginUser().deptId());
        orderMapper.insert(order);
        saveItems(order.getId(), items);
        return order.getId();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, OpOutsourceRequests.Save req) {
        lock(id, req.items());
        MesOpOutsource order = require(id, OpOutsourceStatus.DRAFT);
        apply(order, req);
        List<MesOpOutsourceItem> items = toItems(req, id);
        orderMapper.update(Wrappers.<MesOpOutsource>lambdaUpdate()
                .set(MesOpOutsource::getSupplierId, order.getSupplierId()).set(MesOpOutsource::getOrderDate, order.getOrderDate())
                .set(MesOpOutsource::getDueDate, order.getDueDate()).set(MesOpOutsource::getRemark, order.getRemark())
                .set(MesOpOutsource::getUpdateTime, LocalDateTime.now()).eq(MesOpOutsource::getId, id));
        itemMapper.delete(Wrappers.<MesOpOutsourceItem>lambdaQuery().eq(MesOpOutsourceItem::getOrderId, id));
        saveItems(id, items);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(Long id) {
        lock(id, List.of());
        require(id, OpOutsourceStatus.DRAFT);
        itemMapper.delete(Wrappers.<MesOpOutsourceItem>lambdaQuery().eq(MesOpOutsourceItem::getOrderId, id));
        orderMapper.deleteById(id);
    }

    /**
     * 提交：启用审批时进入审批，否则直接可以执行
     *
     * @return 是否进入审批
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean submit(Long id) {
        lock(id, List.of());
        require(id, OpOutsourceStatus.DRAFT);
        MesOpOutsource order = detail(id);
        return approvalSupport.submit(FLOW, id, Map.of(
                        "amount", order.getTotalAmount().doubleValue(),
                        "totalQty", order.getTotalQty().doubleValue(),
                        "supplierName", order.getSupplierName(),
                        "orderNo", order.getOrderNo()),
                () -> transit(id, OpOutsourceStatus.DRAFT, OpOutsourceStatus.EXECUTING),
                () -> transit(id, OpOutsourceStatus.DRAFT, OpOutsourceStatus.APPROVING),
                instanceId -> orderMapper.update(Wrappers.<MesOpOutsource>lambdaUpdate()
                        .set(MesOpOutsource::getFlowInstanceId, instanceId).eq(MesOpOutsource::getId, id)));
    }

    /** 审批通过 → 执行中；拒绝、撤回 → 退回草稿 */
    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> StatusTransitions.tryChange(orderMapper, MesOpOutsource::getId, id, MesOpOutsource::getStatus,
                OpOutsourceStatus.APPROVING, approved ? OpOutsourceStatus.EXECUTING : OpOutsourceStatus.DRAFT));
    }

    /** 关闭：没有发出的数量不再委外；加工商处还有在制品或收回待检的不能关闭 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void close(Long id) {
        lock(id, List.of());
        MesOpOutsource order = require(id, OpOutsourceStatus.EXECUTING);
        for (MesOpOutsourceItem i : itemMapper.selectByOrder(id)) {
            if (i.getAtSupplierQty().add(i.getCheckingQty()).signum() > 0) {
                throw new BizException("mes.error.opOutsourceNotReceived", order.getOrderNo(), i.getWoNo(), i.getOpName(),
                        plain(i.getAtSupplierQty().add(i.getCheckingQty())));
            }
        }
        transit(id, OpOutsourceStatus.EXECUTING, OpOutsourceStatus.CLOSED);
    }

    // ---------------------------------------------------------------- 发出、收回

    /** 发出：不超过委外单未发出的数量，以及上道工序已完成、本工序没有报工也没有发出的数量 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String send(Long id, OpOutsourceRequests.Move req) {
        lock(id, List.of());
        require(id, OpOutsourceStatus.EXECUTING);
        periodGuard.checkStockOpen(req.bizDate(), "mes.label.opOutsource");
        Map<Long, MesOpOutsourceItem> items = items(id);
        String docNo = docNoService.next(MOVE_NO);
        boolean any = false;
        for (OpOutsourceRequests.MoveItem r : req.items()) {
            BigDecimal qty = Decimals.nz(r.qty());
            if (qty.signum() == 0) {
                continue;
            }
            any = true;
            MesOpOutsourceItem item = item(items, r.itemId());
            MesWorkOrder wo = executable(item.getWoId());
            if (itemMapper.move(item.getId(), qty, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO) == 0) {
                throw new BizException("mes.error.opOutsourceSendExceedsOrder", item.getWoNo(), item.getOpName(), plain(item.getUnsentQty()));
            }
            occupy(wo, item, qty);
            log(docNo, item, OpOutsourceMove.SEND, req, qty, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
            workOrderService.markStarted(wo.getId());
        }
        requireAny(any);
        return docNo;
    }

    /** 收回：合格 + 报废 + 未加工退回不超过在加工商处的数量 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String receive(Long id, OpOutsourceRequests.Move req) {
        lock(id, List.of());
        MesOpOutsource order = require(id, OpOutsourceStatus.EXECUTING);
        periodGuard.checkStockOpen(req.bizDate(), "mes.label.opOutsource");
        Map<Long, MesOpOutsourceItem> items = items(id);
        String docNo = docNoService.next(MOVE_NO);
        boolean any = false;
        for (OpOutsourceRequests.MoveItem r : req.items()) {
            BigDecimal qty = Decimals.nz(r.qty());
            BigDecimal scrap = Decimals.nz(r.scrapQty());
            BigDecimal returned = Decimals.nz(r.returnedQty());
            if (qty.add(scrap).add(returned).signum() == 0) {
                continue;
            }
            any = true;
            MesOpOutsourceItem item = item(items, r.itemId());
            MesWorkOrder wo = executable(item.getWoId());
            boolean qc = Integer.valueOf(1).equals(item.getOutsourceQc());
            BigDecimal good = qc ? BigDecimal.ZERO : qty;
            BigDecimal checking = qc ? qty : BigDecimal.ZERO;
            if (itemMapper.move(item.getId(), BigDecimal.ZERO, good, scrap, returned, checking) == 0) {
                throw new BizException("mes.error.opOutsourceReceiveExceeds", item.getWoNo(), item.getOpName(), plain(item.getAtSupplierQty()));
            }
            MesOpOutsourceLog log = log(docNo, item, OpOutsourceMove.RECEIVE, req, qty.add(scrap).add(returned), good, scrap, returned, checking);
            release(item.getOpId(), good.add(scrap).add(returned));
            reportService.reportOutsource(wo, item.getOpId(), req.bizDate(), good, scrap, source(order, item, log.getId()));
            if (checking.signum() > 0) {
                Long inspectionId = inspectionTaskService.createForOutsource(wo, item.getOpId(), order.getSupplierId(), checking, log.getId(),
                        order.getOrderNo());
                logMapper.update(Wrappers.<MesOpOutsourceLog>lambdaUpdate().set(MesOpOutsourceLog::getInspectionId, inspectionId)
                        .eq(MesOpOutsourceLog::getId, log.getId()));
            }
        }
        requireAny(any);
        refreshStatus(id);
        items.values().stream().map(MesOpOutsourceItem::getWoId).distinct().forEach(woId -> woDocService.completeIfDone(woId, req.bizDate()));
        return docNo;
    }

    /** 撤销收发记录（录错时使用）。收回的数量已被下道工序、完工入库使用，或已经检验确认的不能撤销 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void revoke(Long logId) {
        MesOpOutsourceLog log = logMapper.selectById(logId);
        if (log == null) {
            throw new BizException("mes.error.opOutsourceLogDoesNotExist");
        }
        lock(log.getOrderId(), List.of());
        // 锁定后重新读取：等待期间可能已收回检验或被撤销
        log = logMapper.selectById(logId);
        if (log == null) {
            throw new BizException("mes.error.opOutsourceLogDoesNotExist");
        }
        MesOpOutsource order = orderMapper.selectById(log.getOrderId());
        if (order.getStatus() != OpOutsourceStatus.EXECUTING && order.getStatus() != OpOutsourceStatus.DONE) {
            throw new BizException("mes.error.opOutsourceStatusNotAllowed", order.getOrderNo());
        }
        periodGuard.checkStockOpen(log.getBizDate(), "mes.label.opOutsource");
        MesOpOutsourceItem item = items(order.getId()).get(log.getItemId());
        MesWorkOrder wo = executable(item.getWoId());
        if (logMapper.deleteById(logId) == 0) {
            throw new BizException("mes.error.opOutsourceLogDoesNotExist");
        }
        if (log.getKind() == OpOutsourceMove.SEND) {
            if (itemMapper.move(item.getId(), log.getQty().negate(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO) == 0) {
                throw new BizException("mes.error.opOutsourceSendReceived", plain(item.getAtSupplierQty()));
            }
            release(item.getOpId(), log.getQty());
            woDocService.completeIfDone(wo.getId(), log.getBizDate());
            return;
        }
        if (log.getInspectionId() != null) {
            inspectionTaskService.deleteForOutsource(log.getInspectionId());
        }
        if (itemMapper.move(item.getId(), BigDecimal.ZERO, log.getGoodQty().negate(), log.getScrapQty().negate(), log.getReturnedQty().negate(),
                log.getCheckingQty().negate()) == 0) {
            throw new BizException("mes.error.opOutsourceResent");
        }
        reportService.revokeOutsource(wo, logId);
        occupy(wo, item, log.getGoodQty().add(log.getScrapQty()).add(log.getReturnedQty()));
        if (order.getStatus() == OpOutsourceStatus.DONE) {
            transit(order.getId(), OpOutsourceStatus.DONE, OpOutsourceStatus.EXECUTING);
        }
    }

    // ---------------------------------------------------------------- 收回检验的结果

    /** 检验合格、让步接收、挑选合格：计入合格 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void acceptChecked(Long logId, BigDecimal qty, LocalDate date) {
        settle(logId, qty, qty, BigDecimal.ZERO, date);
    }

    /** 评审报废：计入报废 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void scrapChecked(Long logId, BigDecimal qty, LocalDate date) {
        settle(logId, qty, BigDecimal.ZERO, qty, date);
    }

    /** 评审退货：退回加工商重做，重新成为在加工商处的数量 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void redoChecked(Long logId, BigDecimal qty) {
        settle(logId, qty, BigDecimal.ZERO, BigDecimal.ZERO, null);
    }

    private void settle(Long logId, BigDecimal qty, BigDecimal good, BigDecimal scrap, LocalDate date) {
        MesOpOutsourceLog log = logMapper.selectById(logId);
        if (log != null) {
            workOrderService.lock(List.of(itemMapper.selectById(log.getItemId()).getWoId()));
            orderMapper.selectForUpdate(log.getOrderId());
        }
        if (log == null || logMapper.settleChecking(logId, qty, good, scrap) == 0
                || itemMapper.move(log.getItemId(), BigDecimal.ZERO, good, scrap, BigDecimal.ZERO, qty.negate()) == 0) {
            throw new BizException("mes.error.opOutsourceCheckingChanged");
        }
        BigDecimal done = good.add(scrap);
        if (done.signum() > 0) {
            periodGuard.checkStockOpen(date, "mes.label.opOutsource");
            MesOpOutsourceItem item = itemMapper.selectById(log.getItemId());
            MesOpOutsource order = orderMapper.selectById(log.getOrderId());
            release(item.getOpId(), done);
            reportService.reportOutsource(executable(item.getWoId()), item.getOpId(), date, good, scrap, source(order, item, logId));
        }
        refreshStatus(log.getOrderId());
        if (done.signum() > 0) {
            woDocService.completeIfDone(itemMapper.selectById(log.getItemId()).getWoId(), date);
        }
    }

    private static WoReportService.OutsourceSource source(MesOpOutsource order, MesOpOutsourceItem item, Long logId) {
        return new WoReportService.OutsourceSource(logId, order.getOrderNo(), order.getSupplierId(), item.getPrice(), item.getTaxRate());
    }

    // ---------------------------------------------------------------- 内部

    /** 全部发出并收回（没有待检）时完成 */
    private void refreshStatus(Long orderId) {
        boolean done = itemMapper.selectByOrder(orderId).stream().allMatch(i -> i.getUnsentQty().signum() <= 0
                && i.getAtSupplierQty().signum() == 0 && i.getCheckingQty().signum() == 0);
        if (done) {
            StatusTransitions.tryChange(orderMapper, MesOpOutsource::getId, orderId, MesOpOutsource::getStatus,
                    OpOutsourceStatus.EXECUTING, OpOutsourceStatus.DONE);
        }
    }

    /**
     * 先按 ID 顺序锁定委外单和本次选择的工序涉及的工单，再锁定委外单，之后重新读取状态和数量。
     * 开单、修改、提交、关闭、收发、撤销依次处理
     */
    private void lock(Long id, List<OpOutsourceRequests.Item> selected) {
        Set<Long> woIds = new HashSet<>();
        if (id != null) {
            items(id).values().forEach(i -> woIds.add(i.getWoId()));
        }
        if (!selected.isEmpty()) {
            woOpMapper.selectByIds(selected.stream().map(OpOutsourceRequests.Item::opId).distinct().toList()).forEach(o -> woIds.add(o.getWoId()));
        }
        workOrderService.lock(woIds);
        if (id != null) {
            orderMapper.selectForUpdate(id);
        }
    }

    /** 占用工序的数量：与本厂报工共用上道工序的合格数 */
    private void occupy(MesWorkOrder wo, MesOpOutsourceItem item, BigDecimal qty) {
        List<MesWoOp> ops = woOpMapper.selectByWo(wo.getId());
        MesWoOp op = ops.stream().filter(o -> o.getId().equals(item.getOpId())).findFirst().orElseThrow();
        BigDecimal cap = WoOpQty.cap(wo.getQty(), op, ops);
        if (qty.signum() > 0 && woOpMapper.addOutsourceOpen(op.getId(), qty, cap) == 0) {
            throw new BizException("mes.error.opOutsourceSendExceedsReady", item.getWoNo(), item.getOpName(),
                    plain(WoOpQty.free(wo.getQty(), op, ops)));
        }
    }

    private void release(Long opId, BigDecimal qty) {
        if (qty.signum() > 0) {
            woOpMapper.addOutsourceOpen(opId, qty.negate(), null);
        }
    }

    private MesWorkOrder executable(Long woId) {
        MesWorkOrder wo = workOrderMapper.selectById(woId);
        if (wo == null || !wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.workOrderNotReleasedProduction", wo == null ? "" : wo.getWoNo());
        }
        return wo;
    }

    private MesOpOutsourceLog log(String docNo, MesOpOutsourceItem item, OpOutsourceMove kind, OpOutsourceRequests.Move req, BigDecimal qty,
                                  BigDecimal good, BigDecimal scrap, BigDecimal returned, BigDecimal checking) {
        MesOpOutsourceLog log = new MesOpOutsourceLog();
        log.setDocNo(docNo);
        log.setOrderId(item.getOrderId());
        log.setItemId(item.getId());
        log.setKind(kind);
        log.setBizDate(req.bizDate());
        log.setQty(qty);
        log.setGoodQty(good);
        log.setScrapQty(scrap);
        log.setReturnedQty(returned);
        log.setCheckingQty(checking);
        log.setRemark(req.remark());
        logMapper.insert(log);
        return log;
    }

    private void apply(MesOpOutsource order, OpOutsourceRequests.Save req) {
        ScmSupplier supplier = supplierService.get(req.supplierId());
        if (req.dueDate() != null && req.dueDate().isBefore(req.orderDate())) {
            throw new BizException("mes.error.opOutsourceDueBeforeOrder");
        }
        order.setSupplierId(supplier.getId());
        order.setOrderDate(req.orderDate());
        order.setDueDate(req.dueDate());
        order.setRemark(req.remark());
    }

    /** 每道工序一行，数量不超过还可以安排委外的数量 */
    private List<MesOpOutsourceItem> toItems(OpOutsourceRequests.Save req, Long orderId) {
        List<Long> opIds = req.items().stream().map(OpOutsourceRequests.Item::opId).toList();
        if (opIds.stream().distinct().count() < opIds.size()) {
            throw new BizException("mes.error.opOutsourceDuplicated");
        }
        Map<Long, OpOutsourceViews.Candidate> ops = withQty(orderMapper.selectCandidates(null, null, true, orderId, opIds, opIds.size())).stream()
                .collect(Collectors.toMap(OpOutsourceViews.Candidate::getOpId, Function.identity()));
        return req.items().stream().map(r -> {
            OpOutsourceViews.Candidate c = ops.get(r.opId());
            if (c == null) {
                throw new BizException("mes.error.opOutsourceOpNotAvailable");
            }
            if (r.qty().compareTo(c.getQty()) > 0) {
                throw new BizException("mes.error.opOutsourceQtyExceeds", c.getWoNo(), c.getOpName(), plain(c.getQty()));
            }
            MesOpOutsourceItem item = new MesOpOutsourceItem();
            item.setWoId(c.getWoId());
            item.setOpId(r.opId());
            item.setQty(r.qty());
            item.setPrice(r.price());
            item.setTaxRate(r.taxRate() != null ? r.taxRate() : taxRates.defaultRate().setScale(2, RoundingMode.HALF_UP));
            item.setRemark(r.remark());
            return item;
        }).toList();
    }

    private void saveItems(Long orderId, List<MesOpOutsourceItem> items) {
        items.forEach(i -> i.setOrderId(orderId));
        itemMapper.insertBatch(items);
    }

    /** 填写可安排、可发出的数量，去掉已经全部安排的 */
    private List<OpOutsourceViews.Candidate> withQty(List<OpOutsourceViews.Candidate> list) {
        if (list.isEmpty()) {
            return list;
        }
        Map<Long, Limits> limits = limits(list.stream().map(OpOutsourceViews.Candidate::getWoId).distinct().toList());
        list.forEach(c -> {
            Limits l = limits.get(c.getOpId());
            c.setQty(l.left().subtract(c.getOrderedQty()).max(BigDecimal.ZERO));
            c.setReadyQty(l.ready().min(c.getQty()));
        });
        return list.stream().filter(c -> c.getQty().signum() > 0).toList();
    }

    /**
     * @param left  工序还没有完成的数量
     * @param ready 上道工序已完成、本工序没有报工也没有发出的数量
     */
    private record Limits(BigDecimal left, BigDecimal ready) {
    }

    private Map<Long, Limits> limits(List<Long> woIds) {
        Map<Long, BigDecimal> woQty = workOrderMapper.selectByIds(woIds).stream().collect(Collectors.toMap(MesWorkOrder::getId, MesWorkOrder::getQty));
        List<MesWoOp> all = woOpMapper.selectList(Wrappers.<MesWoOp>lambdaQuery().in(MesWoOp::getWoId, woIds));
        WoOpQty.fillUpstreamScrap(all);
        Map<Long, List<MesWoOp>> byWo = all.stream().collect(Collectors.groupingBy(MesWoOp::getWoId));
        Map<Long, Limits> result = new HashMap<>();
        byWo.forEach((woId, ops) -> ops.forEach(op -> result.put(op.getId(),
                new Limits(WoOpQty.left(woQty.get(woId), op).max(BigDecimal.ZERO), WoOpQty.free(woQty.get(woId), op, ops)))));
        return result;
    }

    private Map<Long, MesOpOutsourceItem> items(Long orderId) {
        return itemMapper.selectByOrder(orderId).stream().collect(Collectors.toMap(MesOpOutsourceItem::getId, Function.identity()));
    }

    private static MesOpOutsourceItem item(Map<Long, MesOpOutsourceItem> items, Long id) {
        MesOpOutsourceItem item = items.get(id);
        if (item == null) {
            throw new BizException("mes.error.opOutsourceOpNotAvailable");
        }
        return item;
    }

    private static void requireAny(boolean any) {
        if (!any) {
            throw new BizException("mes.valid.enterMoveQty");
        }
    }

    private MesOpOutsource require(Long id, OpOutsourceStatus status) {
        MesOpOutsource order = orderMapper.selectById(id);
        if (order == null) {
            throw new BizException("mes.error.opOutsourceDoesNotExist");
        }
        if (order.getStatus() != status) {
            throw new BizException("mes.error.opOutsourceStatusNotAllowed", order.getOrderNo());
        }
        return order;
    }

    private void transit(Long id, OpOutsourceStatus from, OpOutsourceStatus to) {
        if (!StatusTransitions.tryChange(orderMapper, MesOpOutsource::getId, id, MesOpOutsource::getStatus, from, to,
                w -> w.set(MesOpOutsource::getUpdateTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.opOutsourceStatusChanged");
        }
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
