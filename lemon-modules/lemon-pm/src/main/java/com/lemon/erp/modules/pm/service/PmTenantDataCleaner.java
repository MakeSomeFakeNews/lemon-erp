package com.lemon.erp.modules.pm.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.pm.mapper.PmTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账套初始化：项目管理。项目及其任务、工时、费用都是业务数据
 */
@Component
@Order(30)
@RequiredArgsConstructor
public class PmTenantDataCleaner implements TenantDataCleaner {

    private final PmTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("pm_project", "pm_member", "pm_task", "pm_timesheet", "pm_budget", "pm_cost", "pm_revenue",
                        "pm_billing"));
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
