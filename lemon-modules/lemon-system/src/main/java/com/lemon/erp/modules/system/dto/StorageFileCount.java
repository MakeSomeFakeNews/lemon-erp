package com.lemon.erp.modules.system.dto;

/** 保存在某个存储配置中的附件数（所有租户） */
public record StorageFileCount(Long storageId, Long fileCount) {
}
