package com.lemon.erp.modules.system.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

/**
 * 租户独立数据库的连接信息（页面填写和显示）：密码只写不读，修改时为空表示不改
 */
@Data
public class TenantDatabaseInfo {

    /** 服务器地址，为空表示与平台库在同一台服务器 */
    @Size(max = 255, message = "{system.valid.tenantDatabaseFieldTooLong}")
    private String host;

    /** 为空时用默认端口 */
    private Integer port;

    @NotBlank(message = "{system.valid.tenantDatabaseNameRequired}")
    @Size(max = 63, message = "{system.valid.tenantDatabaseFieldTooLong}")
    private String name;

    /** 为空时用平台库的账号和密码 */
    @Size(max = 64, message = "{system.valid.tenantDatabaseFieldTooLong}")
    private String username;

    @ToString.Exclude
    @Size(max = 128, message = "{system.valid.tenantDatabaseFieldTooLong}")
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String password;
}
