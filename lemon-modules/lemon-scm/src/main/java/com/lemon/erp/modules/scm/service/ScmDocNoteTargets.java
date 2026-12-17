package com.lemon.erp.modules.scm.service;

import com.lemon.erp.framework.security.datascope.DataPermissionRule;
import com.lemon.erp.modules.scm.entity.ScmCustomer;
import com.lemon.erp.modules.scm.entity.ScmDelivery;
import com.lemon.erp.modules.scm.entity.ScmDeliveryItem;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.entity.ScmQuotation;
import com.lemon.erp.modules.scm.entity.ScmQuotationItem;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.entity.ScmTradeDocItem;
import com.lemon.erp.modules.scm.mapper.ScmCustomerMapper;
import com.lemon.erp.modules.scm.mapper.ScmDeliveryItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmDeliveryMapper;
import com.lemon.erp.modules.scm.mapper.ScmOrderItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmOrderMapper;
import com.lemon.erp.modules.scm.mapper.ScmQuotationItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmQuotationMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocItemMapper;
import com.lemon.erp.modules.scm.mapper.ScmTradeDocMapper;
import com.lemon.erp.modules.scm.model.DocNoteTarget;
import com.lemon.erp.modules.scm.model.DocNoteTarget.Subject;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.ScmConstants;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.entity.WmsStockDoc;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.WmsConstants;
import com.lemon.erp.modules.wms.service.WmsStockDocService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 供应链可以追加备注、登记待处理事项的记录：客户（客户本身的事项，如暂缓发货）、销售报价、销售订单、发货通知、
 * 销售出库、销售退货、采购订单、采购入库、采购退货
 */
@Component
@RequiredArgsConstructor
public class ScmDocNoteTargets implements DocNoteTargetProvider {

    /** 客户本身的事项（不针对某张单据），暂缓发货登记在客户上时对该客户的全部销售出库生效 */
    public static final String CUSTOMER = "scm_customer";
    /** 销售订单：暂缓发货登记在订单（或其发货通知、出库单）上时对该订单的销售出库生效 */
    public static final String SALES_ORDER = "scm_sales";
    public static final String PURCHASE_ORDER = "scm_purchase";
    public static final String QUOTATION = "scm_quotation";
    public static final String DELIVERY = "scm_delivery";

    private static final DataPermissionRule QUOTATION_RULE = new DataPermissionRule("scm_quotation", "dept_id", "create_by");
    private static final DataPermissionRule DELIVERY_RULE = new DataPermissionRule("scm_delivery", "dept_id", "create_by");

    private final WmsStockDocService stockDocs;
    private final ScmCustomerMapper customerMapper;
    private final ScmOrderMapper orderMapper;
    private final ScmOrderItemMapper orderItemMapper;
    private final ScmQuotationMapper quotationMapper;
    private final ScmQuotationItemMapper quotationItemMapper;
    private final ScmDeliveryMapper deliveryMapper;
    private final ScmDeliveryItemMapper deliveryItemMapper;
    private final ScmTradeDocMapper tradeDocMapper;
    private final ScmTradeDocItemMapper tradeDocItemMapper;

    /** 出入库单的业务类型：scm_ + 种类的路径名（如 scm_salesOut） */
    public static String tradeCode(TradeKind kind) {
        return "scm_" + kind.getPath();
    }

    @Override
    public List<DocNoteTarget> targets() {
        List<DocNoteTarget> list = new ArrayList<>();
        list.add(new DocNoteTarget(CUSTOMER, "scm.label.customer", "scm:customer:list", null, this::customer, null));
        list.add(new DocNoteTarget(QUOTATION, "scm.label.salesQuotation", "scm:quotation:list", QUOTATION_RULE, this::quotation,
                this::quotationLine));
        list.add(new DocNoteTarget(SALES_ORDER, "scm.label.salesOrder", "scm:sales:list", ScmConstants.ORDER_RULE,
                id -> order(id, OrderKind.SALES), this::orderLine));
        list.add(new DocNoteTarget(DELIVERY, "scm.label.deliveryNotice", "scm:delivery:list", DELIVERY_RULE, this::delivery,
                this::deliveryLine));
        list.add(new DocNoteTarget(PURCHASE_ORDER, "scm.label.purchaseOrder", "scm:purchase:list", ScmConstants.ORDER_RULE,
                id -> order(id, OrderKind.PURCHASE), this::orderLine));
        for (TradeKind kind : TradeKind.values()) {
            list.add(new DocNoteTarget(tradeCode(kind), kind.getLabelKey(), "scm:" + kind.getPath() + ":list", ScmConstants.TRADE_RULE,
                    id -> tradeDoc(id, kind), this::tradeLine));
        }
        for (StockBizType kind : List.of(StockBizType.IN, StockBizType.OUT)) {
            list.add(new DocNoteTarget("wms_" + kind.path(), kind.getLabelKey(), "wms:" + kind.path() + ":list",
                    WmsConstants.STOCK_DOC_RULE, id -> stockDoc(id, kind), stockDocs::noteMaterial));
        }
        return list;
    }

    private Subject stockDoc(long id, StockBizType kind) {
        WmsStockDoc d = stockDocs.completedForNote(kind, id);
        return d == null ? null : new Subject(d.getDocNo(), null, null, null, d.getDeptId(), d.getCreateBy());
    }

    private Subject customer(long id) {
        ScmCustomer c = customerMapper.selectById(id);
        return c == null ? null : new Subject(c.getCode(), c.getId(), null, null, null, null);
    }

    private Subject quotation(long id) {
        ScmQuotation q = quotationMapper.selectById(id);
        return q == null ? null : new Subject(q.getQuoteNo(), q.getCustomerId(), null, q.getOrderId(), q.getDeptId(), q.getCreateBy());
    }

    private Long quotationLine(Long docId, Long lineId) {
        ScmQuotationItem item = quotationItemMapper.selectById(lineId);
        return item != null && Objects.equals(item.getQuotationId(), docId) ? item.getMaterialId() : null;
    }

    private Subject order(long id, OrderKind kind) {
        ScmOrder o = orderMapper.selectById(id);
        if (o == null || o.getKind() != kind) {
            return null;
        }
        boolean sales = kind == OrderKind.SALES;
        return new Subject(o.getOrderNo(), sales ? o.getPartnerId() : null, sales ? null : o.getPartnerId(), o.getId(), o.getDeptId(),
                o.getCreateBy());
    }

    private Long orderLine(Long docId, Long lineId) {
        ScmOrderItem item = orderItemMapper.selectById(lineId);
        return item != null && Objects.equals(item.getOrderId(), docId) ? item.getMaterialId() : null;
    }

    private Subject delivery(long id) {
        ScmDelivery d = deliveryMapper.selectById(id);
        return d == null ? null : new Subject(d.getDeliveryNo(), d.getCustomerId(), null, d.getOrderId(), d.getDeptId(), d.getCreateBy());
    }

    private Long deliveryLine(Long docId, Long lineId) {
        ScmDeliveryItem item = deliveryItemMapper.selectById(lineId);
        return item != null && Objects.equals(item.getDeliveryId(), docId) ? item.getMaterialId() : null;
    }

    private Subject tradeDoc(long id, TradeKind kind) {
        ScmTradeDoc d = tradeDocMapper.selectById(id);
        if (d == null || d.getKind() != kind) {
            return null;
        }
        boolean sales = kind.getOrderKind() == OrderKind.SALES;
        return new Subject(d.getDocNo(), sales ? d.getPartnerId() : null, sales ? null : d.getPartnerId(), d.getOrderId(), d.getDeptId(),
                d.getCreateBy());
    }

    private Long tradeLine(Long docId, Long lineId) {
        ScmTradeDocItem item = tradeDocItemMapper.selectById(lineId);
        return item != null && Objects.equals(item.getDocId(), docId) ? item.getMaterialId() : null;
    }
}
