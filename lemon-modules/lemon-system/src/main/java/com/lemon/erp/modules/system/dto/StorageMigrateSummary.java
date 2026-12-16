package com.lemon.erp.modules.system.dto;

/**
 * 本地磁盘中待迁移的文件
 *
 * @param attachments 附件数（所有租户）
 * @param images      公开图片数（头像、商品图片等，按 URL 去重）
 * @param current     当前使用的对象存储名称，使用本地磁盘时为空（不能迁移）
 */
public record StorageMigrateSummary(long attachments, long images, String current) {
}
