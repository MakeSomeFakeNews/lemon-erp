package com.lemon.erp.modules.scm.service;

import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import com.lemon.erp.framework.quality.ShipmentInspection;
import com.lemon.erp.framework.finance.BaseCurrencyProvider;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.company.CompanyProfileProvider;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.Sort;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.framework.data.Sorts;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.scm.dto.OrderItemRequest;
import com.lemon.erp.modules.scm.dto.OrderRequest;
import com.lemon.erp.modules.scm.dto.TradeDocItemRequest;
import com.lemon.erp.modules.scm.dto.TradeDocQuery;
import com.lemon.erp.modules.scm.dto.TradeDocRequest;
import com.lemon.erp.modules.scm.dto.TradePreviewRequest;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.entity.ScmTradeDocItem;
import com.lemon.erp.modules.scm.event.PurchaseFreightEvent;
import com.lemon.erp.modules.scm.event.TradeDocConfirmedEvent;
import com.lemon.erp.modules.scm.event.TradeFreightEvent;
import com.lemon.erp.modules.scm.mapper.ScmOrderItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocMapper;
import com.lemon.erp.modules.scm.model.FreightBearer;
import com.lemon.erp.modules.scm.model.FreightSettle;
import com.lemon.erp.modules.scm.model.OrderStatus;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.OrderSource;
import com.lemon.erp.modules.scm.model.PurchaseFreightCost;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.dto.StockDocItemRequest;
import com.lemon.erp.modules.wms.dto.StockDocRequest;
import com.lemon.erp.modules.wms.entity.WmsStockDoc;
import com.lemon.erp.modules.wms.model.HoldLine;
import com.lemon.erp.modules.wms.model.WmsConstants;
import com.lemon.erp.modules.wms.model.LineWarehouses;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.StockHoldService;
import com.lemon.erp.modules.wms.service.WmsStockDocService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.scm.model.ScmConstants.TRADE_RULE;
import static com.lemon.erp.modules.scm.model.ScmConstants.tax;
import static com.lemon.erp.modules.wms.model.WmsConstants.NO_BATCH;
import static com.lemon.erp.modules.wms.model.WmsConstants.batchOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.joinSerials;
import static com.lemon.erp.modules.wms.model.WmsConstants.locationOrNone;
import static com.lemon.erp.modules.wms.model.WmsConstants.splitSerials;

/**
 * 采购入库 / 采购退货 / 销售出库 / 销售退货：按订单明细录入，或直接开单（生成隐式订单，见 {@link #create}），保存即确认（审核）；
 * 业务参数 scm.tradeDoc.draft 开启时可以先存草稿（{@link ScmTradeDraftService}），草稿审核时按草稿内容走同样的流程。
 * <ol>
 *   <li>回写订单明细的已完成 / 已退货数量（条件更新，不超过可入库 / 可退数量）</li>
 *   <li>生成并确认仓库的出入库单，更新库存、批次、序列号（库存不足等错误整单回滚）</li>
 *   <li>重新计算订单状态，发布 {@link TradeDocConfirmedEvent}，财务据此生成应收 / 应付单</li>
 * </ol>
 * 单价、税率取订单明细，不能修改；销售出库的明细可另选仓库（业务参数 scm.salesOut.lineWarehouse）。单据审核后不能修改、删除，错误的入库 / 出库通过退货冲回。
 */
@Service
@RequiredArgsConstructor
public class ScmTradeDocService {

    private final BaseCurrencyProvider baseCurrency;
    private final ScmTradeDocMapper docMapper;
    private final ScmTradeDocItemMapper itemMapper;
    private final BizRules bizRules;
    private final ScmOrderItemMapper orderItemMapper;
    private final ScmOrderService orderService;
    private final ScmOrderCreditChecker creditChecker;
    private final ScmDocNoteService docNoteService;
    private final WmsStockDocService stockDocService;
    private final DocNoService docNoService;
    private final ApplicationEventPublisher eventPublisher;
    private final StockHoldService holdService;
    private final ObjectProvider<ShipmentInspection> inspections;
    private final ScmReservationService reservationService;
    private final ScmStockCosts stockCosts;
    private final DirectGifts directGifts;
    private final ScmSupplierService supplierService;
    private final CompanyProfileProvider companyProfile;

    /** 单据列表可排序的列（issue #160），与前端列的 sortField 一致 */
    public static final Sorts.Fields SORT_FIELDS = Sorts.fields("docNo", "orderNo", "partnerName", "bizDate", "totalQty", "totalAmount", "wmsDocNo",
            "createByName", "createTime", "discount", "totalWeight");

    /** sort 为列头排序（字段见 {@link #SORT_FIELDS}），为空时按新建顺序倒序 */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<ScmTradeDoc> page(TradeKind kind, long current, long size, TradeDocQuery query, SortParam sort) {
        Sort order = SORT_FIELDS.resolve(sort);
        Page<ScmTradeDoc> page = Page.of(current, size);
        docMapper.selectPageList(page, kind, query, order);
        List<ScmTradeDoc> docs = page.getRecords();
        if (!docs.isEmpty()) {
            Map<Long, String> headers = new java.util.HashMap<>();
            docs.forEach(d -> headers.put(d.getId(), d.getWarehouseName()));
            Map<Long, List<String>> names = LineWarehouses.names(docMapper.selectItemWarehouses(headers.keySet()), headers);
            docs.forEach(d -> d.setWarehouseNames(names.get(d.getId())));
        }
        return PageResult.of(page);
    }

    public ScmTradeDoc detail(TradeKind kind, Long id) {
        ScmTradeDoc doc = DataScopes.load(TRADE_RULE, () -> docMapper.selectById(id));
        if (doc == null || doc.getKind() != kind) {
            throw new BizException("scm.error.doesNotExistAccessDenied2", Messages.get(kind.getLabelKey()));
        }
        ScmTradeDoc detail = docMapper.selectDetail(id);
        detail.setItems(itemMapper.selectByDocId(id));
        return detail;
    }

    /**
     * 新增出入库单：引用订单，或（业务参数 scm.directDoc.enabled 开启时）不选订单直接开单
     *
     * @return 新单据 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long create(TradeKind kind, TradeDocRequest req) {
        return post(kind, req, null);
    }

    /** 出入库并生成单据，不校验出货检验：发货通知出库（出库前已按批次校验）、寄售结算（货物已在客户处） */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    Long createChecked(TradeKind kind, TradeDocRequest req) {
        return create(kind, req, orderService.getAccessible(kind.getOrderKind(), req.orderId()), null);
    }

    /** 只计算引用订单的明细，不修改订单。返回值按请求顺序、本位币显示 */
    public List<Quote> preview(TradeKind kind, TradePreviewRequest req) {
        ScmOrder order = orderService.getAccessible(kind.getOrderKind(), req.orderId());
        return quote(kind, order, previewLines(kind, order, req.items(), req.replenish()), req.orderDiscount(), req.items());
    }

    /** 按订单币种计算，分行录入时上一行的金额会影响下一行可分摊的余额 */
    List<OrderLineAmounts.Pricing> previewLines(TradeKind kind, ScmOrder order, List<TradePreviewRequest.Line> lines, Boolean replenish) {
        Map<Long, ScmOrderItem> states = new HashMap<>();
        for (ScmOrderItem item : orderItemMapper.selectByOrderId(order.getId())) {
            ScmOrderItem copy = new ScmOrderItem();
            BeanUtils.copyProperties(item, copy);
            states.put(item.getId(), copy);
        }
        List<OrderLineAmounts.Pricing> prices = new ArrayList<>(lines.size());
        for (TradePreviewRequest.Line line : lines) {
            ScmOrderItem state = states.get(line.orderItemId());
            if (state == null) {
                throw new BizException("scm.error.rowOrderLineDoesNotBelong", prices.size() + 1, order.getOrderNo());
            }
            if (Decimals.nz(line.qty()).signum() == 0) {
                // 未填数量只回显当前可执行余额的单价，不能占用下一行额度。
                ScmOrderItem snapshot = new ScmOrderItem();
                BeanUtils.copyProperties(state, snapshot);
                state = snapshot;
            }
            prices.add(OrderLineAmounts.preview(state, line.qty(), kind.isReturns(), Boolean.TRUE.equals(replenish)));
        }
        return prices;
    }

    /**
     * 审核草稿时沿用草稿的单据号、制单人和制单部门（审核人为当前用户）
     */
    record Origin(String docNo, Long createBy, Long deptId) {
    }

    /**
     * 出入库并生成单据（审核）：由 {@link #create} 和草稿审核调用，调用方负责事务
     *
     * @param origin 草稿审核时为草稿的单据号、制单人、部门，直接保存时为 null
     */
    Long post(TradeKind kind, TradeDocRequest req, Origin origin) {
        if (kind == TradeKind.SALES_OUT) {
            inspections.ifAvailable(i -> i.checkDirect(materialIds(req)));
        }
        if (req.direct()) {
            return createDirect(kind, req, origin);
        }
        return create(kind, req, orderService.getAccessible(kind.getOrderKind(), req.orderId()), origin);
    }

    private Set<Long> materialIds(TradeDocRequest req) {
        Set<Long> ids = req.items().stream().map(TradeDocItemRequest::materialId).filter(Objects::nonNull).collect(Collectors.toSet());
        List<Long> orderItemIds = req.items().stream().map(TradeDocItemRequest::orderItemId).filter(Objects::nonNull).distinct().toList();
        if (!orderItemIds.isEmpty()) {
            orderItemMapper.selectByIds(orderItemIds).forEach(i -> ids.add(i.getMaterialId()));
        }
        return ids;
    }

    /**
     * 直接开单：按明细生成并直接审核隐式订单（来源 DIRECT，一行明细对应一行订单明细），再按订单出入库，
     * 信用额度、限价、促销、超发、序列号批次、应收应付、成本、提成、追溯都与引用订单相同。
     * 销售出库的买赠赠品随单出库（见 {@link DirectGifts}），单价为 0，不计应收，成本照常结转。
     * 退货不引用原单时隐式订单视为已全部出入库，库存按退货入库 / 出库，应收应付按退货金额冲减
     */
    private Long createDirect(TradeKind kind, TradeDocRequest req, Origin origin) {
        if (!bizRules.bool(ScmBizRules.DIRECT_DOC)) {
            throw new BizException("scm.error.directDocDisabled", Messages.get(kind.getLabelKey()));
        }
        if (req.partnerId() == null) {
            throw new BizException(kind.getOrderKind() == OrderKind.PURCHASE ? "scm.error.directDocSelectSupplier" : "scm.error.directDocSelectCustomer");
        }
        if (kind.isReturns() && Boolean.TRUE.equals(req.replenish())) {
            throw new BizException("scm.error.directOrderNoReplenish");
        }
        if (req.orderDiscount() != null) {
            // 直接开单的优惠填写在整单优惠中（记在隐式订单上）
            throw new BizException("scm.error.orderDiscountNeedsOrder");
        }
        // 买赠的赠品行只用于销售出库：数量由促销规则决定，请求中的赠品行只指定库位、批次、仓库、序列号
        List<TradeDocItemRequest> normal = req.items().stream().filter(r -> !r.isGift()).toList();
        List<TradeDocItemRequest> giftReqs = req.items().stream().filter(TradeDocItemRequest::isGift).toList();
        if (!giftReqs.isEmpty() && kind != TradeKind.SALES_OUT) {
            throw new BizException("scm.error.giftOnlySalesOut");
        }
        if (normal.isEmpty()) {
            throw new BizException("scm.error.directDocNeedsGoods");
        }
        List<OrderItemRequest> lines = new ArrayList<>(normal.size());
        for (int i = 0; i < normal.size(); i++) {
            TradeDocItemRequest r = normal.get(i);
            if (r.materialId() == null) {
                throw new BizException("scm.error.directDocRowSelectMaterial", i + 1);
            }
            if (r.price() == null) {
                throw new BizException("scm.error.directDocRowEnterPrice", i + 1);
            }
            lines.add(new OrderItemRequest(r.materialId(), r.qty(), r.price(), r.taxRate(), req.bizDate(), r.remark(), r.unitName(),
                    r.discountRate(), r.discountAmount()));
        }
        ScmOrder order = orderService.createDirect(kind.getOrderKind(), new OrderRequest(req.partnerId(), req.bizDate(), req.bizDate(),
                req.warehouseId(), req.remark(), lines, null, null, null, null, req.wholeDiscount(), req.invoiceKind(),
                kind == TradeKind.SALES_OUT ? req.freightSettle() : null), req.salesmanId(),
                kind.isReturns(), origin == null);
        // 订单明细按插入顺序与请求的普通明细一一对应，买赠促销生成的赠品行在其后
        List<ScmOrderItem> orderItems = orderItemMapper.selectByOrderId(order.getId());
        List<TradeDocItemRequest> items = new ArrayList<>(req.items().size());
        for (int i = 0; i < normal.size(); i++) {
            TradeDocItemRequest r = normal.get(i);
            items.add(new TradeDocItemRequest(orderItems.get(i).getId(), r.locationId(), r.batchNo(), r.productionDate(), r.expiryDate(),
                    r.qty(), r.serialNos(), r.remark(), null, null, null, r.warehouseId()));
        }
        List<ScmOrderItem> giftItems = orderItems.subList(normal.size(), orderItems.size()).stream()
                .filter(i -> Integer.valueOf(1).equals(i.getGift())).toList();
        items.addAll(directGifts.lines(giftItems, giftReqs, req.warehouseId()));
        if (kind == TradeKind.SALES_OUT) {
            // 按促销规则自动补上的赠品不在请求中，按实际出库的订单明细再校验
            Set<Long> shipped = orderItems.stream().map(ScmOrderItem::getMaterialId).collect(Collectors.toSet());
            inspections.ifAvailable(i -> i.checkDirect(shipped));
        }
        return create(kind, new TradeDocRequest(order.getId(), req.warehouseId(), req.bizDate(), req.remark(), false, items,
                null, null, null, req.freight(), req.freightBearer(), req.carrierSupplierId(), null, null, req.freightSettle(),
                req.freightAccountId()), order, origin);
    }

    private Long create(TradeKind kind, TradeDocRequest req, ScmOrder order, Origin origin) {
        Set<OrderStatus> allowed = kind.isReturns() ? OrderStatus.RETURNABLE : OrderStatus.EXECUTABLE;
        // 锁定订单后按最新状态校验：与关闭串行，关闭计算尾差时不会有进行中的出入库
        OrderStatus status = orderService.lockStatus(order.getId());
        if (!allowed.contains(status)) {
            if (!kind.isReturns()) {
                throw new BizException("scm.error.orderNotApprovedPartiallyCompletedNot", order.getOrderNo(), Messages.get(kind.getLabelKey()));
            }
            if (kind.inbound()) {
                throw new BizException("scm.error.orderHasNoDeliveriesYetCannot", order.getOrderNo());
            }
            throw new BizException("scm.error.orderHasNoReceiptsYetCannot", order.getOrderNo());
        }
        if (kind.isReturns() && Boolean.TRUE.equals(req.replenish()) && order.getSource() == OrderSource.DIRECT) {
            throw new BizException("scm.error.directOrderNoReplenish");
        }
        // 已关闭的订单不再出入库，退货只能退款（补发的数量无法再出入库，关闭时的尾差也已按已出入库数量结算）
        if (kind.isReturns() && Boolean.TRUE.equals(req.replenish()) && status == OrderStatus.CLOSED) {
            throw new BizException("scm.error.closedOrderNoReplenish", order.getOrderNo());
        }
        if (kind == TradeKind.SALES_OUT) {
            creditChecker.checkBeforeShipment(order);
            // 客户或订单有未完成的「暂缓发货」事项（业务参数为禁止时）
            docNoteService.checkBeforeShipment(order);
        }
        FreightSettle preference = salesFreightSettle(kind, req, order);
        Freight freight = checkFreight(kind, req, preference);
        FreightBearer freightBearer = freight == null ? null : freight.bearer();
        if (req.orderDiscount() != null && kind != TradeKind.PURCHASE_IN) {
            throw new BizException("scm.error.orderDiscountOnlyPurchaseIn");
        }
        // 业务参数：销售出库的明细可以各自选择仓库
        boolean lineWarehouse = kind == TradeKind.SALES_OUT && bizRules.bool(ScmBizRules.SALES_OUT_LINE_WAREHOUSE);
        Map<Long, ScmOrderItem> orderItems = orderItemMapper.selectByOrderId(order.getId()).stream()
                .collect(Collectors.toMap(ScmOrderItem::getId, Function.identity()));
        String docNo = origin != null ? origin.docNo() : docNoService.next(kind.getPrefix());

        TradeLineDiscounts.Executed used = !kind.isReturns()
                && orderItems.values().stream().anyMatch(i -> Decimals.positive(i.getDiscountAmount()))
                ? TradeLineDiscounts.executed(itemMapper.selectPostings(order.getId())) : null;
        List<ScmTradeDocItem> items = new ArrayList<>(req.items().size());
        List<OrderLineAmounts.Pricing> prices = new ArrayList<>(req.items().size());
        // 业务参数：允许超收 / 超发的比例
        BigDecimal overRate = kind.isReturns() ? BigDecimal.ZERO : BigDecimal.valueOf(bizRules.number(
                kind.getOrderKind() == OrderKind.PURCHASE ? ScmBizRules.PURCHASE_OVER_RATE : ScmBizRules.SALES_OVER_RATE));
        for (int i = 0; i < req.items().size(); i++) {
            TradeDocItemRequest r = req.items().get(i);
            ScmOrderItem orderItem = orderItems.get(r.orderItemId());
            if (orderItem == null) {
                throw new BizException("scm.error.rowOrderLineDoesNotBelong", i + 1, order.getOrderNo());
            }
            orderItem.requireReturnShareVerified();
            int updated = kind.isReturns() ? orderItemMapper.addReturn(orderItem.getId(), r.qty(), Boolean.TRUE.equals(req.replenish()))
                    : orderItemMapper.addDone(orderItem.getId(), r.qty(), overRate);
            if (updated == 0) {
                // 重新读取最新数量提示
                ScmOrderItem latest = orderItemMapper.selectById(orderItem.getId());
                BigDecimal max = kind.isReturns() ? latest.netQty() : latest.remainingQty();
                if (!kind.isReturns() && overRate.signum() > 0) {
                    max = latest.getQty().multiply(Decimals.HUNDRED.add(overRate)).divide(Decimals.HUNDRED, 4, RoundingMode.DOWN)
                            .subtract(latest.getDoneQty()).add(latest.getReplenishQty());
                }
                throw new BizException("scm.error.rowQuantityExceeds", i + 1, orderItem.getMaterialCode(), orderItem.getMaterialName(),
                        Messages.get(kind.isReturns() ? "scm.label.returnableQuantity" : overRate.signum() > 0 ? "scm.label.quantityAllowedOverReceiptOverDelivery" : "scm.label.openQuantity"), plain(max));
            }
            // 本行金额（订单币种）：最后一批取 订单行金额 − 已出入库金额，累计金额精确等于订单行金额
            ScmOrderItem current = orderItemMapper.selectById(orderItem.getId());
            boolean replenish = kind.isReturns() && Boolean.TRUE.equals(req.replenish());
            OrderLineAmounts.Pricing pricing = OrderLineAmounts.pricing(current, r.qty(), kind.isReturns(), replenish);
            BigDecimal amountFc = pricing.amount();
            BigDecimal share = !kind.isReturns() ? pricing.discountShare()
                    : replenish ? pricing.discountShare().negate() : BigDecimal.ZERO;
            if (orderItemMapper.addAmounts(orderItem.getId(), !kind.isReturns() ? amountFc : replenish ? amountFc.negate() : BigDecimal.ZERO,
                    kind.isReturns() && !replenish ? amountFc : BigDecimal.ZERO, share,
                    kind.isReturns() && !replenish ? pricing.discountShare() : BigDecimal.ZERO,
                    OrderLineAmounts.openChange(current, r.qty(), pricing, kind.isReturns(), replenish)) != 1) {
                throw new BizException("scm.error.orderAmountsInconsistent", order.getOrderNo());
            }
            prices.add(pricing);
            ScmTradeDocItem item = toItem(kind, r, orderItem, rate(order), pricing);
            if (!kind.isReturns() && Decimals.positive(current.getDiscountAmount())) {
                TradeLineDiscounts.Amounts discount = used.allocate(current, r.qty(), rate(order));
                item.setDiscountAmount(discount.base());
                item.setLineDiscountFc(discount.original());
            }
            if (lineWarehouse && !orderItem.isVirtualGoods() && r.warehouseId() != null && !r.warehouseId().equals(req.warehouseId())) {
                item.setWarehouseId(r.warehouseId());
            }
            items.add(item);
        }

        // 订单履约按订单币种记录，本单手工优惠在本位币中分摊，不改写订单原有的履约基准。
        List<Quote> quotes = quote(kind, order, prices, req.orderDiscount(), req.items().stream()
                .map(line -> new TradePreviewRequest.Line(line.orderItemId(), line.qty())).toList());
        BigDecimal discountAdjust = BigDecimal.ZERO;
        for (int i = 0; i < items.size(); i++) {
            ScmTradeDocItem item = items.get(i);
            Quote q = quotes.get(i);
            item.setAmount(q.amount());
            item.setAmountFc(q.amountFc());
            item.setDiscountShareFc(q.discountShareFc());
            item.setPrice(q.price());
            item.setGrossPrice(q.grossPrice());
            item.setTaxAmount(q.taxAmount() == null ? tax(q.amount(), item.getTaxRate()) : q.taxAmount());
            item.setDiscountShare(q.discountShare());
            if (q.lineDiscount() != null) {
                item.setDiscountAmount(q.lineDiscount());
                item.setLineDiscountFc(q.lineDiscountFc());
            }
            if (item.getDiscountAmount().signum() > 0) {
                applyLineDiscount(item);
            }
            discountAdjust = discountAdjust.add(q.discountShare().subtract(q.defaultDiscountShare()));
        }
        // 正式审核在订单锁内核对原报价。拒绝时本事务的明细数量、履约余额及草稿变更都回滚。
        BigDecimal totalAmount = Decimals.sum(items, ScmTradeDocItem::getAmount);
        checkQuote(req.quotedAmount(), totalAmount);
        checkQuotedLines(req.quotedLineAmounts(), quotes);

        // 采购运费入账方式：供应商代垫的计入存货成本，本公司承担的按业务参数（入库时确定，记在单据上）；其他种类的运费不分摊
        PurchaseFreightCost freightCost = freightBearer == null || kind != TradeKind.PURCHASE_IN ? null : freightBearer == FreightBearer.COMPANY
                ? bizRules.option(ScmBizRules.PURCHASE_FREIGHT_COST, PurchaseFreightCost.class) : PurchaseFreightCost.INVENTORY;
        if (freightCost == PurchaseFreightCost.INVENTORY) {
            // 采购运费按各行不含税金额分摊，计入存货成本；计入当期费用的不分摊（明细的分摊额为 0）
            List<BigDecimal> shares = ScmFreights.allocate(req.freight(),
                    items.stream().map(i -> i.getAmount().subtract(i.getTaxAmount())).toList(), items.stream().map(ScmTradeDocItem::getQty).toList());
            for (int i = 0; i < items.size(); i++) {
                items.get(i).setFreightShare(shares.get(i));
            }
        }

        // 小规模纳税人：采购的进项税额不能抵扣，入库成本按含税金额
        boolean taxInCost = kind.getOrderKind() == OrderKind.PURCHASE && companyProfile.smallScale();
        // 虚拟商品（服务项目）不管库存：不进入仓库出入库单，不扣库存、不校验库存、不预留、不生成库存流水，出库成本为 0；
        // 全部是虚拟商品时不生成仓库出入库单（wms_doc_id 为空）
        List<ScmTradeDocItem> stockItems = items.stream().filter(i -> !orderItems.get(i.getOrderItemId()).isVirtualGoods()).toList();
        WmsStockDoc stockDoc = stockItems.isEmpty() ? null : confirmStock(kind, req, order, stockItems, docNo, taxInCost);

        LoginUser user = SecurityUtils.getLoginUser();
        Long deptId = origin != null ? origin.deptId() : user.deptId();
        ScmTradeDoc doc = new ScmTradeDoc();
        doc.setDocNo(docNo);
        doc.setKind(kind);
        doc.setOrderId(order.getId());
        doc.setPartnerId(order.getPartnerId());
        doc.setWarehouseId(req.warehouseId());
        doc.setBizDate(req.bizDate());
        doc.setTotalQty(Decimals.sum(items, ScmTradeDocItem::getQty));
        doc.setTotalAmount(totalAmount);
        doc.setTaxAmount(Decimals.sum(items, ScmTradeDocItem::getTaxAmount));
        doc.setCurrency(order.getCurrency() == null ? baseCurrency.code() : order.getCurrency());
        doc.setExchangeRate(rate(order));
        doc.setAmountFc(Decimals.sum(quotes, Quote::amountFc));
        doc.setWmsDocId(stockDoc == null ? null : stockDoc.getId());
        doc.setWmsDocNo(stockDoc == null ? null : stockDoc.getDocNo());
        doc.setRemark(req.remark());
        doc.setReplenish(kind.isReturns() && Boolean.TRUE.equals(req.replenish()) ? 1 : 0);
        doc.setTaxInCost(taxInCost);
        doc.setDiscountAmount(Decimals.sum(items, ScmTradeDocItem::getDiscountShare));
        doc.setDiscountAdjust(discountAdjust);
        doc.setLineDiscount(Decimals.sum(items, ScmTradeDocItem::getDiscountAmount));
        doc.setTotalWeight(Decimals.sum(items, ScmTradeDocItem::getWeight));
        doc.setFreight(freightBearer == null ? BigDecimal.ZERO : Decimals.money(req.freight()));
        doc.setFreightBearer(freightBearer);
        doc.setFreightCost(freightCost);
        doc.setCarrierSupplierId(freight == null ? null : freight.carrierId());
        doc.setFreightSettle(freight == null ? preference : freight.settle());
        doc.setFreightAccountId(freight == null ? null : freight.accountId());
        doc.setDeptId(deptId);
        // 制单人：草稿的制单人（为空时由插件填当前用户）；审核人为当前用户
        doc.setCreateBy(origin != null ? origin.createBy() : null);
        doc.setPostBy(user.userId());
        doc.setPostTime(java.time.LocalDateTime.now());
        docMapper.insert(doc);
        items.forEach(i -> i.setDocId(doc.getId()));
        itemMapper.insertBatch(items);

        orderService.refreshStatus(order.getId());
        if (kind == TradeKind.SALES_OUT) {
            reservationService.releaseIfDone(order.getId());
        }
        BigDecimal sign = BigDecimal.valueOf(kind.sign());
        eventPublisher.publishEvent(new TradeDocConfirmedEvent(doc.getId(), kind, docNo, order.getPartnerId(),
                req.bizDate(), doc.getTotalAmount().multiply(sign), doc.getTaxAmount().multiply(sign), doc.getCurrency(),
                doc.getExchangeRate(), doc.getAmountFc().multiply(sign)));
        if (freight != null && kind == TradeKind.PURCHASE_IN) {
            // 采购运费应付：供应商代垫计入该供应商，本公司承担付给承运商
            eventPublisher.publishEvent(new PurchaseFreightEvent(doc.getId(), docNo, freightBearer == FreightBearer.COMPANY
                    ? freight.carrierId() : order.getPartnerId(), req.bizDate(), doc.getFreight(), deptId,
                    freightCost == PurchaseFreightCost.EXPENSE));
        } else if (freight != null) {
            // 销售出库、销售退货、采购退货的运费：费用支出单 / 承运商应付、往来单位的代垫运费单据
            eventPublisher.publishEvent(new TradeFreightEvent(doc.getId(), kind, docNo, order.getPartnerId(), req.bizDate(),
                    doc.getFreight(), freightBearer, freight.settle(), freight.carrierId(), freight.accountId(), deptId));
        }
        return doc.getId();
    }

    /**
     * 生成并确认仓库的出入库单（实物明细），带上实时库存成本：成本单价、业务单价（不含税）和往来单位
     *
     * @param stockItems 实物明细（不含虚拟商品）
     */
    private WmsStockDoc confirmStock(TradeKind kind, TradeDocRequest req, ScmOrder order, List<ScmTradeDocItem> stockItems, String docNo, boolean taxInCost) {
        ScmStockCosts.Priced stockReq = stockCosts.enrich(kind, order, stockItems, taxInCost, new StockDocRequest(kind.getStockBizType().name(),
                req.warehouseId(), null, req.bizDate(), req.remark(),
                stockItems.stream().map(ScmTradeDocService::toStockItem).toList()));
        if (kind == TradeKind.PURCHASE_RETURN) {
            // 退货先解冻该订单的不合格、待检库存
            holdService.releaseForReturn(order.getId(), holdLines(req.warehouseId(), stockItems));
        }
        Runnable consumeReservations = kind == TradeKind.SALES_OUT ? () -> {
            // 先按实际发货仓核销，再释放所有仓库中超过本行未发数量的预留。
            stockItems.forEach(i -> reservationService.consume(i.getOrderItemId(), warehouseOf(i, req.warehouseId()), i.getQty()));
            stockItems.stream().map(ScmTradeDocItem::getOrderItemId).distinct().sorted().forEach(reservationService::trim);
        } : null;
        WmsStockDoc stockDoc = stockDocService.createConfirmed(kind.getStockKind(), stockReq.request(), docNo, consumeReservations,
                stockReq.amounts());
        if (kind == TradeKind.PURCHASE_IN) {
            // 需要来料检验的物料冻结为待检，检验合格后放行
            holdService.holdForInspection(docNo, order.getId(), order.getPartnerId(), holdLines(req.warehouseId(), stockItems));
        }
        return stockDoc;
    }

    /**
     * 记录采购运费生成的应付单。由财务模块处理 {@link PurchaseFreightEvent} 时调用，与入库同一事务
     */
    public void bindFreightBill(Long docId, Long billId) {
        docMapper.update(Wrappers.<ScmTradeDoc>lambdaUpdate().set(ScmTradeDoc::getFreightBillId, billId).eq(ScmTradeDoc::getId, docId));
    }

    /**
     * 记录销售出库、销售退货、采购退货的运费生成的单据。由财务模块处理 {@link TradeFreightEvent} 时调用，与出入库同一事务
     *
     * @param carrierBillId 月结的承运商应付单
     * @param partnerBillId 往来单位的代垫运费单据（应收 / 红字应收 / 红字应付）
     * @param ioId          现付的费用支出单
     */
    public void bindFreight(Long docId, Long carrierBillId, Long partnerBillId, Long ioId) {
        docMapper.update(Wrappers.<ScmTradeDoc>lambdaUpdate()
                .set(ScmTradeDoc::getFreightBillId, carrierBillId)
                .set(ScmTradeDoc::getFreightPartnerBillId, partnerBillId)
                .set(ScmTradeDoc::getFreightIoId, ioId)
                .eq(ScmTradeDoc::getId, docId));
    }

    /** 本次出库优先，未指定时沿用销售订单。未登记运费时也保留偏好，供后续物流发运使用。 */
    static FreightSettle salesFreightSettle(TradeKind kind, TradeDocRequest req, ScmOrder order) {
        if (kind != TradeKind.SALES_OUT) {
            return null;
        }
        return req.freightSettle() != null || order == null ? req.freightSettle() : order.getFreightSettle();
    }

    /**
     * 规范化后的运费
     *
     * @param settle    付给承运商的方式（销售出库、采购退货）
     * @param carrierId 承运商（供应商）
     * @param accountId 现付的付款账户
     */
    record Freight(FreightBearer bearer, FreightSettle settle, Long carrierId, Long accountId) {
    }

    /**
     * 按单据种类规范运费（草稿保存、审核共用，只校验取值组合，不校验必填）：
     * <ul>
     *   <li>采购入库：供应商代垫（默认）/ 本公司承担，本公司承担时记录承运商</li>
     *   <li>销售出库：本公司承担（默认）/ 代垫运费（客户承担），付给承运商现付（默认，记录付款账户）/ 月结</li>
     *   <li>销售退货：只有客户代垫（客户已付给承运商，没有承运商、付款方式）</li>
     *   <li>采购退货：只有代垫运费（本公司替供应商垫付），付给承运商现付（默认）/ 月结</li>
     * </ul>
     *
     * @return 没有运费时为 null
     */
    static Freight normalizeFreight(TradeKind kind, TradeDocRequest req, FreightSettle preference) {
        if (!req.hasFreight()) {
            return null;
        }
        FreightBearer bearer = req.freightBearer() != null ? req.freightBearer() : switch (kind) {
            case PURCHASE_IN, PURCHASE_RETURN -> FreightBearer.SUPPLIER;
            case SALES_OUT -> FreightBearer.COMPANY;
            case SALES_RETURN -> FreightBearer.CUSTOMER;
        };
        boolean valid = switch (kind) {
            case PURCHASE_IN -> bearer != FreightBearer.CUSTOMER;
            case SALES_OUT -> bearer != FreightBearer.SUPPLIER;
            case SALES_RETURN -> bearer == FreightBearer.CUSTOMER;
            case PURCHASE_RETURN -> bearer == FreightBearer.SUPPLIER;
        };
        if (!valid) {
            throw new BizException(kind == TradeKind.PURCHASE_IN ? "scm.error.freightBearerInvalid" : "scm.error.freightBearerNotAllowed",
                    Messages.get(kind.getLabelKey()));
        }
        if (kind == TradeKind.PURCHASE_IN) {
            return new Freight(bearer, null, bearer == FreightBearer.COMPANY ? req.carrierSupplierId() : null, null);
        }
        if (kind == TradeKind.SALES_RETURN) {
            return new Freight(bearer, null, null, null);
        }
        FreightSettle settle = preference != null ? preference : req.freightSettle();
        if (settle == null) {
            settle = FreightSettle.CASH;
        }
        return new Freight(bearer, settle, req.carrierSupplierId(), settle == FreightSettle.CASH ? req.freightAccountId() : null);
    }

    /**
     * 审核时校验运费：采购入库本公司承担、月结时必须选择承运商（供应商），现付时必须选择付款账户（是否为现金 / 银行科目由财务生成费用支出单时校验）
     *
     * @return 运费，没有运费时为 null
     */
    private Freight checkFreight(TradeKind kind, TradeDocRequest req, FreightSettle preference) {
        Freight freight = normalizeFreight(kind, req, preference);
        if (freight == null) {
            return null;
        }
        boolean carrierRequired = kind == TradeKind.PURCHASE_IN ? freight.bearer() == FreightBearer.COMPANY : freight.settle() == FreightSettle.MONTHLY;
        if (carrierRequired && freight.carrierId() == null) {
            throw new BizException(kind == TradeKind.PURCHASE_IN ? "scm.error.freightSelectCarrier" : "scm.error.freightMonthlySelectCarrier");
        }
        if (freight.settle() == FreightSettle.CASH && freight.accountId() == null) {
            throw new BizException("scm.error.freightSelectAccount");
        }
        if (freight.carrierId() != null) {
            supplierService.get(freight.carrierId());
        }
        return freight;
    }

    /** 报价金额、优惠、单价均为本位币。Fc 后缀是订单币种，默认优惠用于还原手工改动前的分摊 */
    public record Quote(Long materialId, BigDecimal amount, BigDecimal discountShare, BigDecimal price, BigDecimal grossPrice,
                        BigDecimal defaultDiscountShare, BigDecimal amountFc, BigDecimal discountShareFc,
                        String currency, BigDecimal exchangeRate, BigDecimal lineDiscount, BigDecimal lineDiscountFc, BigDecimal taxAmount) {
    }

    /** 预览、草稿与正式过账共用本位币和订单币的分摊。手工优惠按本位币输入，整单只换算一次 */
    List<Quote> quote(TradeKind kind, ScmOrder order, List<OrderLineAmounts.Pricing> prices, BigDecimal discount,
                      List<TradePreviewRequest.Line> lines) {
        BigDecimal rate = rate(order);
        List<OrderLineAmounts.Pricing> base = prices.stream().map(p -> p.inBase(rate)).toList();
        List<BigDecimal> gross = base.stream().map(p -> p.amount().add(p.discountShare())).toList();
        List<BigDecimal> grossFc = prices.stream().map(p -> p.amount().add(p.discountShare())).toList();
        List<BigDecimal> net;
        List<BigDecimal> netFc;
        if (discount == null) {
            net = base.stream().map(OrderLineAmounts.Pricing::amount).toList();
            netFc = prices.stream().map(OrderLineAmounts.Pricing::amount).toList();
        } else {
            if (kind != TradeKind.PURCHASE_IN) {
                throw new BizException("scm.error.orderDiscountOnlyPurchaseIn");
            }
            BigDecimal total = Decimals.sum(gross);
            if (discount.signum() < 0) {
                throw new BizException("scm.error.orderDiscountNegative");
            }
            if (discount.compareTo(total) > 0) {
                throw new BizException("scm.error.orderDiscountExceedsTotal", plain(total));
            }
            BigDecimal totalFc = Decimals.sum(grossFc);
            BigDecimal discountFc = discount.compareTo(total) == 0 ? totalFc
                    : discount.divide(rate, 2, RoundingMode.HALF_UP).min(totalFc);
            net = WholeDiscounts.allocate(gross, discount);
            netFc = WholeDiscounts.allocate(grossFc, discountFc);
        }
        // 过账时已锁定订单，预览和草稿也按相同的成交明细冲回。直接退货的隐式订单没有历史明细。
        Map<Long, TradeReturnBalance> balances = kind.isReturns()
                ? TradeReturnBalance.of(itemMapper.selectPostings(order.getId()), rate) : Map.of();
        List<Quote> result = new ArrayList<>(prices.size());
        for (int i = 0; i < prices.size(); i++) {
            OrderLineAmounts.Pricing line = base.get(i);
            TradePreviewRequest.Line request = lines.get(i);
            TradeReturnBalance balance = balances.get(request.orderItemId());
            if (balance != null) {
                TradeReturnBalance.Refund refund = balance.take(request.qty());
                result.add(new Quote(line.materialId(), refund.amount(), refund.share(), refund.price(), refund.grossPrice(),
                        refund.share(), refund.amountFc(), refund.shareFc(), order.getCurrency(), rate, refund.lineDiscount(), refund.lineDiscountFc(), refund.taxAmount()));
                continue;
            }
            BigDecimal price = discount == null || Decimals.nz(request.qty()).signum() == 0 ? line.price()
                    : net.get(i).divide(request.qty(), 4, RoundingMode.HALF_UP);
            result.add(new Quote(line.materialId(), net.get(i), gross.get(i).subtract(net.get(i)), price, line.grossPrice(),
                    line.discountShare(), netFc.get(i), grossFc.get(i).subtract(netFc.get(i)), order.getCurrency(), rate, null, null, null));
        }
        return result;
    }

    static void checkQuotedLines(List<BigDecimal> expected, List<Quote> actual) {
        if (expected == null) {
            return;
        }
        if (expected.size() != actual.size()) {
            throw new BizException("scm.error.tradeDraftChanged");
        }
        for (int i = 0; i < expected.size(); i++) {
            BigDecimal value = expected.get(i);
            if (value != null && value.compareTo(actual.get(i).amount()) != 0) {
                throw new BizException("scm.error.tradeLineAmountChanged", i + 1, value, actual.get(i).amount());
            }
        }
    }

    static void checkQuote(BigDecimal expected, BigDecimal actual) {
        if (expected != null && expected.compareTo(actual) != 0) {
            throw new BizException("scm.error.tradeDraftAmountChanged", expected, actual);
        }
    }

    /** 订单汇率，本位币为 1 */
    static BigDecimal rate(ScmOrder order) {
        return order.getExchangeRate() == null ? BigDecimal.ONE : order.getExchangeRate();
    }

    /**
     * 单价、金额按订单汇率折算为本位币
     *
     * @param pricing 本行订单币种的成交金额和单价
     */
    private static ScmTradeDocItem toItem(TradeKind kind, TradeDocItemRequest r, ScmOrderItem orderItem, BigDecimal rate,
                                          OrderLineAmounts.Pricing pricing) {
        ScmTradeDocItem item = new ScmTradeDocItem();
        item.setOrderItemId(orderItem.getId());
        item.setMaterialId(orderItem.getMaterialId());
        // 虚拟商品（服务项目）没有库位、批次、序列号
        boolean virtual = orderItem.isVirtualGoods();
        item.setLocationId(virtual ? locationOrNone(null) : locationOrNone(r.locationId()));
        // 按物料的管理方式规范批次、序列号（与仓库单据一致）
        boolean batchManaged = !virtual && Integer.valueOf(1).equals(orderItem.getBatchEnabled());
        item.setBatchNo(batchManaged ? batchOrNone(r.batchNo()) : NO_BATCH);
        if (kind == TradeKind.PURCHASE_IN && batchManaged) {
            item.setProductionDate(r.productionDate());
            item.setExpiryDate(r.expiryDate());
        }
        item.setQty(r.qty());
        OrderLineAmounts.Pricing base = pricing.inBase(rate);
        item.setPrice(base.price());
        item.setTaxRate(orderItem.getTaxRate());
        item.setAmount(base.amount());
        item.setTaxAmount(tax(item.getAmount(), item.getTaxRate()));
        item.setGrossPrice(base.grossPrice());
        item.setDiscountShare(base.discountShare());
        // 直接退货的隐式订单尚无历史单据。引用订单的退货改用成交余额，正向执行按未履约余额分摊。
        BigDecimal discount = kind.isReturns() ? proportion(orderItem.getDiscountAmount(), r.qty(), orderItem.getQty(), 2)
                : BigDecimal.ZERO;
        item.setLineDiscountFc(discount);
        item.setDiscountAmount(Decimals.money(discount.multiply(rate)));
        item.setWeight(proportion(orderItem.getWeight(), r.qty(), orderItem.getQty(), 4));
        item.setSerialNos(!virtual && Integer.valueOf(1).equals(orderItem.getSerialEnabled()) ? joinSerials(splitSerials(r.serialNos())) : null);
        item.setRemark(r.remark());
        return item;
    }

    /** 本次实际折前价和折扣率只反映本批，避免用混合了历史成交的全行折扣率。 */
    private static void applyLineDiscount(ScmTradeDocItem item) {
        BigDecimal discount = item.getDiscountAmount();
        BigDecimal original = item.getAmount().add(item.getDiscountShare()).add(discount);
        item.setOrigPrice(original.divide(item.getQty(), 4, RoundingMode.HALF_UP));
        item.setDiscountRate(discount.multiply(Decimals.HUNDRED).divide(original, 2, RoundingMode.HALF_UP));
    }

    /** 订单行数值按 本次数量 / 订单行数量 的比例折算（订单行数量为 0 或数值为空时为 0） */
    private static BigDecimal proportion(BigDecimal value, BigDecimal qty, BigDecimal orderQty, int scale) {
        if (value == null || value.signum() == 0 || orderQty == null || orderQty.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return value.multiply(qty).divide(orderQty, scale, java.math.RoundingMode.HALF_UP);
    }

    /** 明细的实际仓库：明细仓库，为空取表头仓库 */
    private static Long warehouseOf(ScmTradeDocItem item, Long headerWarehouseId) {
        return item.getWarehouseId() != null ? item.getWarehouseId() : headerWarehouseId;
    }

    private static List<HoldLine> holdLines(Long warehouseId, List<ScmTradeDocItem> items) {
        return items.stream().map(i -> new HoldLine(warehouseId, i.getLocationId() == null ? 0L : i.getLocationId(),
                i.getMaterialId(), i.getBatchNo() == null ? "" : i.getBatchNo(), i.getQty(), WmsConstants.splitSerials(i.getSerialNos()))).toList();
    }

    private static StockDocItemRequest toStockItem(ScmTradeDocItem i) {
        return new StockDocItemRequest(i.getMaterialId(), i.getLocationId(), null, i.getBatchNo(), i.getProductionDate(),
                i.getExpiryDate(), i.getQty(), i.getSerialNos(), i.getRemark(), i.getWarehouseId());
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
