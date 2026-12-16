package com.lemon.erp.modules.system.model;

/**
 * 对象存储服务商（「存储配置」）：都按 S3 兼容接口访问，服务商只用于页面带出服务地址格式和访问风格的建议值
 */
public enum StorageVendor {
    /** 阿里云 OSS */
    ALIYUN_OSS,
    /** 腾讯云 COS */
    TENCENT_COS,
    /** 华为云 OBS */
    HUAWEI_OBS,
    /** 七牛云 Kodo */
    QINIU_KODO,
    /** MinIO（自建） */
    MINIO,
    /** AWS S3 */
    AWS_S3,
    /** 其他 S3 兼容服务 */
    OTHER
}
