package com.lemon.erp.framework.file;

import org.springframework.stereotype.Component;

/**
 * 默认的存储工厂：S3 兼容对象存储
 */
@Component
public class S3FileStoreFactory implements FileStoreFactory {

    @Override
    public FileStore create(StorageConfig config, String secretKey) {
        return new S3FileStore(config, secretKey);
    }
}
