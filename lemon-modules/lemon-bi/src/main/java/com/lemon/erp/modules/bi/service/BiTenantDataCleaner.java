package com.lemon.erp.modules.bi.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.bi.mapper.BiTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账套初始化：商务智能。事实表和同步日志随业务数据清除（下次同步全量重建）；自定义报表、仪表盘、投屏链接、预警规则保留
 */
@Component
@Order(20)
@RequiredArgsConstructor
public class BiTenantDataCleaner implements TenantDataCleaner {

    private final BiTenantDataMapper mapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("bi_fact_sales", "bi_fact_purchase", "bi_fact_inventory", "bi_fact_production",
                        "bi_fact_finance", "bi_fact_hr", "bi_fact_crm", "bi_fact_project", "bi_etl_log"),
                TenantTable.keep("bi_report", "bi_dashboard", "bi_screen_share", "bi_alert_rule"));
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
    }
}
