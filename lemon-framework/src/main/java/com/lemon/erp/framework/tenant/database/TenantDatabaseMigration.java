package com.lemon.erp.framework.tenant.database;

/**
 * 建立 / 升级租户库中不在 init.sql 里的表（如 Flowable 的 ACT_* 表）。
 * 在该租户的上下文中、事务之外调用：开通租户时一次，之后每次启动时一次，必须可重复执行
 */
public interface TenantDatabaseMigration {

    void migrate();
}
