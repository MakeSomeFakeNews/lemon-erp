package com.lemon.erp.modules.scm.service;

import com.lemon.erp.framework.workflow.FlowBusiness;
import com.lemon.erp.modules.scm.model.OrderKind;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static com.lemon.erp.framework.workflow.FlowBusiness.Variable.*;

/**
 * 供应链模块接入审批的流程及发起时传入的流程变量（流程设计器的条件分支可选），与各 Service 中 flowApi.start 传入的变量保持一致；流程名称、变量名称为消息键
 */
@Configuration
public class ScmFlowBusinesses {

    @Bean
    public FlowBusiness purchaseOrderFlow() {
        return FlowBusiness.of("scm_purchase_order", "scm.label.purchaseOrderApproval",
                number("amount", "scm.label.orderAmount"),
                number("wholeDiscount", "scm.label.flowWholeDiscount"),
                text("orderNo", "scm.label.orderNo"))
                .withRecord("scm_purchase", ScmOrderService.flowOf(OrderKind.PURCHASE));
    }

    /** 变量与 {@link ScmPurchaseContractService#submit} 发起时传入的一致 */
    @Bean
    public FlowBusiness purchaseContractFlow() {
        return FlowBusiness.of(ScmPurchaseContractService.PROCESS_KEY, "scm.label.purchaseContractApproval",
                number("amount", "scm.label.contractAmount"),
                dict("contractType", "scm.label.contractType", "scm_contract_type"),
                text("contractNo", "scm.label.contractNo"));
    }

    /**
     * 变量与 {@link ScmOrderService#approve} 发起时传入的一致：belowMinPrice / belowCost 为 1 表示有低于最低售价 / 成本价、
     * 控制方式为「需审批」且提交人没有豁免权限的明细（见 {@link ScmSalesPriceGuard}），可在设计器中设置条件分支（如等于 1 时增加主管审批）
     */
    @Bean
    public FlowBusiness salesOrderFlow() {
        return FlowBusiness.of("scm_sales_order", "scm.label.salesOrderApproval",
                number("amount", "scm.label.orderAmount"),
                number("wholeDiscount", "scm.label.flowWholeDiscount"),
                number("lineDiscount", "scm.label.flowLineDiscount"),
                number("belowMinPrice", "scm.label.flowBelowMinPrice"),
                number("belowCost", "scm.label.flowBelowCost"),
                text("orderNo", "scm.label.orderNo"))
                .withRecord("scm_sales", ScmOrderService.flowOf(OrderKind.SALES));
    }

    @Bean
    public FlowBusiness requisitionFlow() {
        return FlowBusiness.of("scm_requisition", "scm.label.purchaseRequisitionApproval",
                text("reqNo", "scm.label.requisitionNo"));
    }

    @Bean
    public FlowBusiness quotationFlow() {
        return FlowBusiness.of("scm_quotation", "scm.label.salesQuotationApproval",
                number("totalAmount", "scm.label.quotationAmount"),
                number("discountRate", "scm.label.lowestDiscountRateEGMeans"),
                number("wholeDiscount", "scm.label.flowWholeDiscount"),
                number("wholeDiscountRate", "scm.label.flowWholeDiscountRate"),
                text("quoteNo", "scm.label.quotationNo"));
    }

    @Bean
    public FlowBusiness orderChangeFlow() {
        return FlowBusiness.of("scm_order_change", "scm.label.orderChangeApproval",
                select("kind", "scm.label.orderType", OrderKind.values()),
                number("amountDelta", "scm.label.changeAmountDifferencePositiveIncrease"),
                number("wholeDiscount", "scm.label.flowWholeDiscountAfterChange"),
                number("wholeDiscountDelta", "scm.label.flowWholeDiscountDelta"),
                text("orderNo", "scm.label.orderNo"));
    }
}
