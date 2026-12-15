package com.lemon.erp.modules.scm.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.scm.mapper.ScmTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 账套初始化：供应链模块。客户、供应商及其价格资料为基础资料；价格记忆来自出入库单，随业务数据清除
 */
@Component
@Order(80)
@RequiredArgsConstructor
public class ScmTenantDataCleaner implements TenantDataCleaner {

    private final ScmTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("scm_price_memory", "scm_requisition", "scm_requisition_item", "scm_inquiry",
                        "scm_inquiry_item", "scm_inquiry_quote", "scm_inquiry_supplier", "scm_quotation", "scm_quotation_item",
                        "scm_supplier_eval", "scm_order", "scm_order_change", "scm_order_change_item", "scm_order_item",
                        "scm_promotion_usage", "scm_rebate", "scm_rebate_tier", "scm_rebate_item", "scm_channel_report",
                        "scm_channel_report_item", "scm_trade_doc", "scm_trade_doc_item", "scm_trade_draft",
                        "scm_trade_draft_item", "scm_shipment", "scm_delivery", "scm_wave", "scm_delivery_package",
                        "scm_delivery_package_item", "scm_delivery_item", "scm_delivery_pick", "scm_shipment_track",
                        "scm_purchase_contract", "scm_purchase_contract_item", "scm_tender", "scm_tender_item",
                        "scm_tender_supplier", "scm_bid", "scm_bid_item", "scm_asn", "scm_asn_item", "scm_doc_note", "scm_doc_note_log"),
                TenantTable.master("scm_supplier", "scm_supplier_price", "scm_supplier_price_tier", "scm_price_list",
                        "scm_price_control", "scm_customer_price", "scm_customer", "scm_promotion"));
    }

    @Override
    public Set<String> masterRecordTypes() {
        return Set.of("scm_customer", "scm_supplier");
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
