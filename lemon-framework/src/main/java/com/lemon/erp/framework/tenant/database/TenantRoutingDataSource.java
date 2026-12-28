package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.framework.tenant.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 按当前租户取连接：使用独立数据库的租户从自己的连接池取，其他（包括没有租户上下文时）从平台库取。
 * 替换原来的 dataSource，MyBatis、Flowable 和事务管理器都使用它
 */
class TenantRoutingDataSource extends DelegatingDataSource {

    private final ObjectProvider<TenantDataSources> sources;

    TenantRoutingDataSource(DataSource platform, ObjectProvider<TenantDataSources> sources) {
        super(platform);
        this.sources = sources;
    }

    @Override
    public Connection getConnection() throws SQLException {
        Long tenantId = TenantContext.get();
        // 平台库不需要查找，启动初始化时 TenantDataSources 也还不可用
        if (tenantId == null || TenantContext.PLATFORM_TENANT_ID.equals(tenantId)) {
            return super.getConnection();
        }
        DataSource pool = sources.getObject().poolOf(tenantId);
        return pool == null ? super.getConnection() : pool.getConnection();
    }
}
