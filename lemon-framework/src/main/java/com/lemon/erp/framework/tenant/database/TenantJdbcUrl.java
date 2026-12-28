package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.common.exception.BizException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 由平台库的 JDBC 地址得到租户库的地址：只替换服务器和库名，连接参数沿用平台库的配置。
 * 不接受页面填写完整的 JDBC 地址，避免通过连接参数读取服务器文件等
 */
final class TenantJdbcUrl {

    private static final Pattern SERVER = Pattern.compile("(jdbc:(?:mysql|mariadb|postgresql)://)([^/?]+)/([^?]*)(\\?.*)?");
    private static final Pattern H2_MEMORY = Pattern.compile("(jdbc:h2:mem:)([^;]+)(;.*)?");
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]{0,253}[A-Za-z0-9])?");
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_-]{0,62}");

    private TenantJdbcUrl() {
    }

    static String of(String platformUrl, TenantDatabase db) {
        if (db.name() == null || !NAME.matcher(db.name()).matches()) {
            throw new BizException("framework.error.tenantDatabaseNameInvalid");
        }
        Matcher server = SERVER.matcher(platformUrl);
        if (server.matches()) {
            String url = server.group(1) + address(server.group(2), db) + "/" + db.name() + orEmpty(server.group(4));
            // 没有这个参数时，Flowable 检查 ACT_* 表会查到同一服务器上平台库的表，不在租户库中建表
            return url.startsWith("jdbc:mysql:") ? withParameter(url, "nullCatalogMeansCurrent", "true") : url;
        }
        Matcher h2 = H2_MEMORY.matcher(platformUrl);
        if (h2.matches()) {
            return h2.group(1) + db.name() + orEmpty(h2.group(3));
        }
        throw new BizException("framework.error.tenantDatabaseUnsupported");
    }

    /** MySQL 连接时自动建库（账号需要有 CREATE 权限）；其他数据库需要先建好空库 */
    static String createIfMissing(String url) {
        return url.startsWith("jdbc:mysql:") ? withParameter(url, "createDatabaseIfNotExist", "true") : url;
    }

    private static String withParameter(String url, String name, String value) {
        return url.contains(name + "=") ? url : url + (url.contains("?") ? "&" : "?") + name + "=" + value;
    }

    private static String address(String platformAddress, TenantDatabase db) {
        if (db.host() == null) {
            return platformAddress;
        }
        if (!HOST.matcher(db.host()).matches() || db.port() != null && (db.port() < 1 || db.port() > 65535)) {
            throw new BizException("framework.error.tenantDatabaseHostInvalid");
        }
        return db.port() == null ? db.host() : db.host() + ":" + db.port();
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
