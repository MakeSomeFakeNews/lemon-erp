package com.lemon.erp.framework.tenant.database;

/**
 * 租户不存在：不能确定数据在哪个数据库，拒绝访问，不能当作共享数据库处理
 */
public class TenantNotFoundException extends IllegalStateException {

    public TenantNotFoundException(Long tenantId) {
        super("租户 " + tenantId + " 不存在"); // i18n-ignore 内部错误，不返回给前端
    }
}
