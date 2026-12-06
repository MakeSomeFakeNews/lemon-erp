package com.lemon.erp.modules.monitor.service;

import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 账套初始化：系统监控。操作日志、登录日志是审计记录，不随初始化删除（初始化本身也记入操作日志），
 * 需要时在「操作日志」「登录日志」中按时间清理
 */
@Component
@Order(110)
public class MonitorTenantDataCleaner implements TenantDataCleaner {

    @Override
    public List<TenantTable> tables() {
        return TenantTable.keep("sys_oper_log", "sys_login_log");
    }

    @Override
    public void clean(TenantResetContext context) {
        // 只保留，不删除
    }
}
