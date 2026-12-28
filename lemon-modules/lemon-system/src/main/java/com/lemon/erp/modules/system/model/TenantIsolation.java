package com.lemon.erp.modules.system.model;

/**
 * 租户的数据隔离方式，开通时选择，之后不能修改
 */
public enum TenantIsolation {
    /** 共享数据库：与其他租户在同一个库，按 tenant_id 隔离 */
    SHARED,
    /** 独立数据库：租户的业务数据、账号、流程都在自己的库中，连接信息见 sys_tenant_database */
    DATABASE
}
