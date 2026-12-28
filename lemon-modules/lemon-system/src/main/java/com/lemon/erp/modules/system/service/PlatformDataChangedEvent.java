package com.lemon.erp.modules.system.service;

/**
 * 平台共享的数据（菜单、字典、套餐、租户信息）有变化，提交后同步到使用独立数据库的租户（{@link SysTenantSyncService}）
 */
public record PlatformDataChangedEvent() {
}
