package com.lemon.erp.modules.system.dto;

import com.lemon.erp.framework.tenant.reset.TenantResetScope;

import java.util.List;

/**
 * 账套初始化的结果（同时记入操作日志）
 *
 * @param scope          清理范围
 * @param totalRows      删除的总行数
 * @param tables         删除了数据的表及行数，按行数从多到少
 * @param kickedSessions 下线的其他会话数
 * @param durationMillis 耗时（毫秒）
 */
public record DataResetResult(TenantResetScope scope, long totalRows, List<Table> tables, int kickedSessions,
                              long durationMillis) {

    public record Table(String name, long rows) {
    }
}
