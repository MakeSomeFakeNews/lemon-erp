package com.lemon.erp.modules.system.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.system.model.StorageVendor;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 对象存储配置（「系统管理 → 存储配置」，平台级，所有租户共用）：S3 兼容接口。
 * 最多一个为当前使用（新文件保存到这里），没有时使用本地磁盘；保存过文件的配置不能删除、不能修改路径前缀
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_storage_config")
public class SysStorageConfig extends BaseEntity {

    @NotBlank(message = "{system.valid.storageNameRequired}")
    @Size(max = 64, message = "{system.valid.storageNameTooLong}")
    private String name;

    @NotNull(message = "{system.valid.storageVendorRequired}")
    private StorageVendor vendor;

    /** 服务地址，如 https://oss-cn-hangzhou.aliyuncs.com */
    @NotBlank(message = "{system.valid.storageEndpointRequired}")
    @Size(max = 255, message = "{system.valid.storageEndpointTooLong}")
    private String endpoint;

    /** 区域，为空时为 us-east-1 */
    @Size(max = 64, message = "{system.valid.storageRegionTooLong}")
    private String region;

    @NotBlank(message = "{system.valid.storageBucketRequired}")
    @Size(max = 128, message = "{system.valid.storageBucketTooLong}")
    private String bucket;

    @NotBlank(message = "{system.valid.storageAccessKeyRequired}")
    @Size(max = 128, message = "{system.valid.storageAccessKeyTooLong}")
    private String accessKey;

    /** 加密保存，只写不读：页面返回掩码，修改时为空表示不改 */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Size(max = 512, message = "{system.valid.storageSecretKeyTooLong}")
    private String secretKey;

    /** 路径风格访问（endpoint/bucket/key），MinIO 等需要 */
    private Boolean pathStyle;

    /** 公开访问域名（CDN 或桶的外网域名），为空时公开图片经后端转发 */
    @Size(max = 100, message = "{system.valid.storagePublicDomainTooLong}")
    private String publicDomain;

    /** 对象键前缀，保存过文件后不能修改 */
    @Size(max = 50, message = "{system.valid.storagePathPrefixTooLong}")
    private String pathPrefix;

    /** 是否为当前使用的存储 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Boolean isDefault;

    /** 是否保存过文件 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Boolean used;

    @Size(max = 255, message = "{system.valid.remarkCannotExceedCharacters}")
    private String remark;

    /** SecretKey 掩码（如 abc****wxyz） */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private String secretKeyMask;

    /** 保存在该存储中的附件数（所有租户），列表展示用 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private Long attachmentCount;
}
