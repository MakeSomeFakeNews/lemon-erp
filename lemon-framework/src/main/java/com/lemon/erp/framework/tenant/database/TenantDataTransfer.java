package com.lemon.erp.framework.tenant.database;

/**
 * 把已有的共享租户迁移到独立数据库时，复制 / 清理不能按 {@code tenant_id} 直接取得的数据，由所属模块实现：
 * 没有租户列的关联表（用户角色等）、流程引擎的表。
 * 有 {@code tenant_id} 的表不用实现，按 {@code TenantDataCleaner.tables()} 中的声明自动处理。
 */
public interface TenantDataTransfer {

    /** 复制到租户库，在有 tenant_id 的表复制之后调用 */
    void copy(TenantDataCopier copier);

    /** 迁移完成后删除共享库中的旧数据，在有 tenant_id 的表删除之前调用 */
    void purge(TenantDataCopier copier);
}
