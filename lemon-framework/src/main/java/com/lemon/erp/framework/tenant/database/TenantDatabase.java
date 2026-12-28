package com.lemon.erp.framework.tenant.database;

import java.util.Objects;

/**
 * 租户独立数据库的连接信息。数据库类型、驱动和连接参数与平台库相同
 *
 * @param host     服务器地址，为空表示与平台库在同一台服务器
 * @param port     端口，为空时用默认端口（host 为空时忽略）
 * @param name     数据库名
 * @param username 账号，为空时用平台库的账号和密码
 * @param password 密码（明文，只在内存中使用）
 */
public record TenantDatabase(Long tenantId, String host, Integer port, String name, String username, String password) {

    public TenantDatabase withTenantId(Long id) {
        return new TenantDatabase(id, host, port, name, username, password);
    }

    /** 是否同一个数据库（不比较账号密码） */
    public boolean sameAddress(TenantDatabase other) {
        return Objects.equals(host, other.host) && Objects.equals(port, other.port) && Objects.equals(name, other.name);
    }

    /** 不输出密码，避免写入日志 */
    @Override
    public String toString() {
        return "TenantDatabase[tenantId=" + tenantId + ", host=" + host + ", port=" + port + ", name=" + name + ", username=" + username + "]";
    }
}
