package com.lemon.erp.modules.system.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 租户独立数据库的连接信息（平台库，不返回前端，页面使用 {@code TenantDatabaseInfo}）
 */
@Data
@TableName("sys_tenant_database")
public class SysTenantDatabase {

    /** 租户 ID */
    @TableId(type = IdType.INPUT)
    private Long id;

    /** 服务器地址，空字符串表示与平台库在同一台服务器 */
    private String host;

    /** 端口，0 表示默认端口 */
    private Integer port;

    private String dbName;

    /** 账号，为空时用平台库的账号 */
    private String username;

    /** 加密保存（SecretCipher） */
    @ToString.Exclude
    private String password;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
