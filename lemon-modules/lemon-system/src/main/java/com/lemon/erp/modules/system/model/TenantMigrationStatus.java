package com.lemon.erp.modules.system.model;

/**
 * 租户从共享数据库迁移到独立数据库的状态
 */
public enum TenantMigrationStatus {
    /** 停用租户，等待正在处理的请求结束 */
    PREPARING(true),
    /** 复制数据 */
    COPYING(true),
    /** 复制完成，等待所有实例使用新的数据库 */
    SWITCHING(true),
    /** 清理共享数据库中的旧数据 */
    PURGING(true),
    DONE(false),
    /** 失败：迁移失败时租户仍使用共享数据库，数据没有变化 */
    FAILED(false);

    private final boolean running;

    TenantMigrationStatus(boolean running) {
        this.running = running;
    }

    public boolean isRunning() {
        return running;
    }
}
