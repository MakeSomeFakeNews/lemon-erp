package com.lemon.erp.framework.tenant;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * SaaS 多租户配置（lemon.tenant）
 */
@Data
@ConfigurationProperties(prefix = "lemon.tenant")
public class TenantProperties {

    /** 是否开启 SaaS 模式：关闭时只有平台租户，登录不需要选择租户，租户管理菜单隐藏 */
    private boolean enabled = false;

    /**
     * 平台共享的表（不按租户隔离，没有 tenant_id 列）：菜单、字典、系统参数、存储配置、定时任务、租户与套餐，
     * 以及只以全局唯一 ID 关联的用户角色、角色菜单、角色部门关系表
     */
    private Set<String> ignoreTables = new LinkedHashSet<>(Set.of(
            "sys_menu", "sys_dict_type", "sys_dict_data", "sys_job", "sys_job_log",
            "sys_tenant", "sys_tenant_database", "sys_tenant_package", "sys_tenant_package_menu",
            "sys_user_role", "sys_role_menu", "sys_role_dept", "sys_config", "sys_storage_config",
            // 登录前按 openid 查找租户的索引，有 tenant_id，由 SysMiniappBindings 指定租户
            "sys_miniapp_user"));

    /** 独立数据库的租户（每个租户一个连接池） */
    private Database database = new Database();

    @Data
    public static class Database {

        /** 每个租户库的最大连接数；空闲时全部释放。总连接数约为「租户库数 × 本值 × 后端实例数」，注意数据库的 max_connections */
        private int maxPoolSize = 10;

        /** 空闲连接保留时间 */
        private Duration idleTimeout = Duration.ofMinutes(5);

        /** 取连接的等待时间：某个租户库不可用时尽快失败，不拖住请求线程 */
        private Duration connectionTimeout = Duration.ofSeconds(5);

        /** 后台重新读取连接信息的间隔：其他实例修改后最多经过这么久生效，修改后等两倍时间（{@link #settleTime}）才能启用租户 */
        private Duration refreshInterval = Duration.ofMinutes(1);

        /** 平台数据与租户库的定时对账间隔：补上失败或并发时遗漏的同步 */
        private Duration syncInterval = Duration.ofMinutes(10);

        /** 迁移到独立数据库时，停用租户后等待正在处理的请求结束的时间 */
        private Duration quiesceTime = Duration.ofSeconds(10);

        /** 建表脚本，为空时用 jar 中的 db/init.sql（PostgreSQL 为 db/init-postgresql.sql）；只执行其中的建表、建索引语句 */
        private String schemaLocation;

        /** 修改连接信息后，确保所有实例都已使用新连接的等待时间 */
        public Duration settleTime() {
            return refreshInterval.multipliedBy(2);
        }
    }
}
