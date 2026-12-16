package com.lemon.erp.framework.file;

/**
 * 保存的非公开文件（业务附件）所在位置
 *
 * @param storageId 存储配置 ID，本地磁盘为 null
 * @param path      存储内的路径：本地为相对附件目录的路径，对象存储为完整的对象键
 */
public record StoredFile(Long storageId, String path) {
}
