package com.lemon.erp.modules.system.dto;

import com.lemon.erp.modules.system.model.TenantMigrationStatus;

/**
 * 租户迁移的进度
 *
 * @param table     正在复制的表
 * @param rows      已复制的行数
 * @param message   失败原因
 * @param updatedAt 最近更新时间（毫秒），长时间不变说明执行它的实例已停止
 */
public record TenantMigrationState(TenantMigrationStatus status, String table, long rows, String message, long updatedAt) {
}
