package com.lemon.erp.framework.file;

/**
 * 对象存储配置（「系统管理 → 存储配置」，平台级，所有租户共用），由 {@link StorageConfigProvider} 提供
 *
 * @param id           配置 ID，文件记录（附件的 storage_id、图片 URL）据此找到所在存储
 * @param endpoint     服务地址，如 https://oss-cn-hangzhou.aliyuncs.com
 * @param region       区域，为空时为 us-east-1（MinIO 等不区分区域的服务）
 * @param secretKey    加密后的 SecretKey（{@link com.lemon.erp.framework.crypto.SecretCipher}），使用时才解密
 * @param pathStyle    路径风格访问（endpoint/bucket/key），MinIO 等需要；否则为虚拟主机风格（bucket.endpoint/key）
 * @param publicDomain 公开访问域名（CDN 或桶的外网域名，如 https://img.example.com），为空时公开图片经后端 /api/storage/** 转发
 * @param pathPrefix   对象键前缀（如 erp），保存过文件后不能修改
 * @param current      是否为当前使用的存储（新文件保存到这里），最多一个；没有时使用本地磁盘
 * @param used         是否保存过文件（保存过的配置不能删除）
 */
public record StorageConfig(Long id, String name, String endpoint, String region, String bucket, String accessKey, String secretKey,
                            boolean pathStyle, String publicDomain, String pathPrefix, boolean current, boolean used) {

    /** 对象键前缀，非空时以 / 结尾 */
    public String keyPrefix() {
        return pathPrefix == null || pathPrefix.isEmpty() ? "" : pathPrefix + "/";
    }

    /** 连接参数的指纹：变化时重建客户端 */
    String fingerprint() {
        return String.join("\n", endpoint, String.valueOf(region), bucket, accessKey, String.valueOf(secretKey), String.valueOf(pathStyle));
    }
}
