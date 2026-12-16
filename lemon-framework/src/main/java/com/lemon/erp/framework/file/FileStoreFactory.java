package com.lemon.erp.framework.file;

/**
 * 按存储配置创建 {@link FileStore}，默认实现为 S3 兼容对象存储（{@link S3FileStoreFactory}）
 */
public interface FileStoreFactory {

    /**
     * @param secretKey 解密后的 SecretKey
     */
    FileStore create(StorageConfig config, String secretKey);
}
