package com.lemon.erp.framework.tenant.database;

import java.util.List;

/**
 * 独立数据库租户的连接信息来源，由系统模块实现（sys_tenant_database）
 */
public interface TenantDatabaseProvider {

    /**
     * 租户的独立数据库；使用共享数据库的租户返回 null。
     * 租户不存在时抛出 {@link TenantNotFoundException}；登记为独立数据库但连接信息缺失、无法解密时必须抛出异常，不能返回 null（否则会读写到共享库）
     */
    TenantDatabase find(Long tenantId);

    /** 使用独立数据库的租户 */
    List<Long> dedicatedTenantIds();
}
