package com.lemon.erp.modules.system.dto;

/** 本地磁盘中待迁移的附件 */
public record LocalAttachment(Long id, Long tenantId, String storagePath) {
}
