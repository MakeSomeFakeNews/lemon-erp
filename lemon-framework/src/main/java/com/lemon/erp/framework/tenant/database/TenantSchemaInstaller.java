package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.tenant.TenantProperties;
import com.zaxxer.hikari.HikariDataSource;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 在租户的空库中建表：执行 init.sql 中的建表、建索引语句，不执行 DROP 和初始数据
 * （平台租户的示例数据、默认账号不能进入租户库，租户的基础数据由各模块的 TenantInitializer 写入）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantSchemaInstaller {

    private static final Pattern DDL = Pattern.compile("(CREATE (TABLE|INDEX|UNIQUE INDEX)|ALTER TABLE|COMMENT ON) .*", Pattern.DOTALL);

    private final TenantDataSources sources;
    private final TenantProperties properties;
    private final DataSourceProperties platform;
    private final ResourceLoader resourceLoader;

    /** 只接受空库：避免误把平台库、其他租户或其他系统的库当作租户库 */
    public void install(TenantDatabase database) {
        List<String> statements = ddl();
        try (HikariDataSource pool = sources.open(database, true, 1); Connection connection = connect(pool)) {
            if (hasTables(connection)) {
                throw new BizException("framework.error.tenantDatabaseNotEmpty", database.name());
            }
            try (Statement statement = connection.createStatement()) {
                for (String sql : statements) {
                    statement.execute(sql);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to create tables in {}", database, e);
            throw new BizException("framework.error.tenantDatabaseInstallFailed", database.name(), e.getMessage());
        }
    }

    private static Connection connect(HikariDataSource pool) {
        try {
            return pool.getConnection();
        } catch (SQLException e) {
            log.warn("Failed to connect to tenant database {}", pool.getPoolName(), e);
            throw new BizException("framework.error.tenantDatabaseConnectFailed", rootMessage(e));
        }
    }

    private static boolean hasTables(Connection connection) throws SQLException {
        try (ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(), "%", null)) {
            return tables.next();
        }
    }

    private List<String> ddl() {
        String location = properties.getDatabase().getSchemaLocation();
        if (!StringUtils.hasText(location)) {
            location = platform.determineUrl().startsWith("jdbc:postgresql:")
                    ? "classpath:db/init-postgresql.sql" : "classpath:db/init.sql";
        }
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            throw new BizException("framework.error.tenantDatabaseScriptMissing", location);
        }
        try {
            return ddl(resource.getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new BizException("framework.error.tenantDatabaseScriptMissing", location);
        }
    }

    /** 脚本中每条语句从行首开始、以行尾的分号结束，注释单独成行 */
    static List<String> ddl(String script) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (line.isBlank() || line.stripLeading().startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            String trimmed = line.stripTrailing();
            if (trimmed.endsWith(";")) {
                String sql = current.toString().strip();
                if (DDL.matcher(sql).matches()) {
                    result.add(sql.substring(0, sql.length() - 1));
                }
                current.setLength(0);
            }
        }
        return result;
    }

    public static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
