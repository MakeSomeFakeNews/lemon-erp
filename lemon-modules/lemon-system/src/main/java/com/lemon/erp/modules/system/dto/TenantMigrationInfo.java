package com.lemon.erp.modules.system.dto;

/**
 * @param state    最近一次迁移的进度，没有时为空
 * @param residual 已使用独立数据库，但共享数据库中还有迁移前的旧数据
 */
public record TenantMigrationInfo(TenantMigrationState state, boolean residual) {
}
