package com.lemon.erp.modules.crm.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.crm.mapper.CrmTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 账套初始化：客户关系。客户经营信息、联系人为基础资料
 */
@Component
@Order(40)
@RequiredArgsConstructor
public class CrmTenantDataCleaner implements TenantDataCleaner {

    private final CrmTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("crm_lead", "crm_followup", "crm_opportunity", "crm_contract", "crm_collection_plan",
                        "crm_opportunity_item", "crm_stage_log", "crm_campaign", "crm_ticket", "crm_ticket_log",
                        "crm_ticket_part"),
                TenantTable.master("crm_customer", "crm_contact"));
    }

    @Override
    public Set<String> masterRecordTypes() {
        return Set.of("crm_customer");
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
