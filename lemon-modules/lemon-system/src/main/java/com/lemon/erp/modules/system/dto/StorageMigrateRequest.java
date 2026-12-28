package com.lemon.erp.modules.system.dto;

/**
 * 迁移本地文件的一批：从上一批返回的位置继续
 *
 * @param databaseTenantId 上一批返回的数据库（以租户 ID 表示，平台库为平台租户），第一批为空
 * @param attachmentAfter 上一批处理到的附件 ID，第一批为空
 * @param imageAfter      上一批处理到的图片 URL，第一批为空
 */
public record StorageMigrateRequest(Long databaseTenantId, Long attachmentAfter, String imageAfter) {
}
