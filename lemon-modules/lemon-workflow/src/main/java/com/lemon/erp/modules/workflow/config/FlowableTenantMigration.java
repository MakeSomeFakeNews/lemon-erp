package com.lemon.erp.modules.workflow.config;

import com.lemon.erp.framework.tenant.database.TenantDatabaseMigration;
import lombok.RequiredArgsConstructor;
import org.flowable.engine.ProcessEngine;
import org.flowable.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在租户的独立数据库中建立 / 升级流程引擎的 ACT_* 表，与引擎启动时对平台库的处理相同（flowable.database-schema-update）。
 * 流程数据与业务单据在同一个库、同一个事务中；引擎只有一个，按当前租户的数据源读写
 */
@Component
@RequiredArgsConstructor
public class FlowableTenantMigration implements TenantDatabaseMigration {

    private final ProcessEngine processEngine;
    private final DataSource dataSource;
    /** 本实例已处理过的数据库：表结构只随程序版本变化，启动后处理一次即可 */
    private final Set<String> migrated = ConcurrentHashMap.newKeySet();

    @Override
    public void migrate() {
        String database = currentDatabase();
        ProcessEngineConfigurationImpl config = (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();
        if (config.getSchemaManagementCmd() == null || migrated.contains(database)) {
            return;
        }
        config.getCommandExecutor().execute(config.getSchemaCommandConfig(), config.getSchemaManagementCmd());
        migrated.add(database);
    }

    private String currentDatabase() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.getMetaData().getURL();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
