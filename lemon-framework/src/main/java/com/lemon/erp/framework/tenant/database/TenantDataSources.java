package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantProperties;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 租户使用的数据库：默认在平台库中（共享数据库，按 tenant_id 隔离），登记了独立数据库的租户各有一个连接池，首次访问时建立。
 * 未开启 SaaS 模式时只有平台库。
 * <p>
 * 每条 SQL 都会查找，因此请求线程只读内存：连接信息首次访问时读取，之后由后台线程定期重新读取，
 * 读取时不持有锁（持锁查询平台库会与占满连接池的事务互相等待）
 */
@Slf4j
@Component
public class TenantDataSources implements DisposableBean {

    /** 连接信息变化后，旧连接池等正在执行的 SQL 结束再关闭 */
    private static final long RETIRE_SECONDS = 60;
    /** 在平台库中 */
    private static final Entry SHARED = new Entry(null, null);

    /** @param database 为空表示在平台库中 */
    private record Entry(TenantDatabase database, HikariDataSource pool) {
    }

    private final TenantProperties properties;
    private final DataSourceProperties platform;
    private final ObjectProvider<TenantDatabaseProvider> provider;
    private final Map<Long, Entry> entries = new ConcurrentHashMap<>();
    /** 尚未登记、只对当前线程有效的连接（{@link #callWith}） */
    private final ThreadLocal<Entry> pending = new ThreadLocal<>();
    private final ScheduledExecutorService background;

    public TenantDataSources(TenantProperties properties, DataSourceProperties platform, ObjectProvider<TenantDatabaseProvider> provider) {
        this.properties = properties;
        this.platform = platform;
        this.provider = provider;
        this.background = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tenant-datasource");
            t.setDaemon(true);
            return t;
        });
        if (properties.isEnabled()) {
            long interval = properties.getDatabase().getRefreshInterval().toMillis();
            background.scheduleWithFixedDelay(this::refreshAll, interval, interval, TimeUnit.MILLISECONDS);
        }
    }

    /** 租户是否使用独立数据库 */
    public boolean isDedicated(Long tenantId) {
        return entry(tenantId).database() != null;
    }

    /** 租户数据所在的数据库：独立数据库为租户 ID，否则为平台租户 ID；两个租户相同表示在同一个库中 */
    public Long databaseOf(Long tenantId) {
        return isDedicated(tenantId) ? tenantId : TenantContext.PLATFORM_TENANT_ID;
    }

    /** 独立数据库的连接池，在平台库中的返回 null */
    DataSource poolOf(Long tenantId) {
        return entry(tenantId).pool();
    }

    /** 使用独立数据库的租户 */
    public List<Long> dedicatedTenantIds() {
        TenantDatabaseProvider p = properties.isEnabled() ? provider.getIfAvailable() : null;
        return p == null ? List.of() : p.dedicatedTenantIds();
    }

    /** 全部数据库，各用一个租户代表：平台租户（平台库）和使用独立数据库的租户 */
    public List<Long> scopes() {
        List<Long> list = new ArrayList<>();
        list.add(TenantContext.PLATFORM_TENANT_ID);
        list.addAll(dedicatedTenantIds());
        return list;
    }

    /** 在每个数据库中执行一次（不加租户条件的跨租户处理），任何一个库失败时抛出 */
    public void forEachDatabase(Runnable action) {
        scopes().forEach(tenantId -> TenantContext.runAs(tenantId, action));
    }

    /** 在每个数据库中查询，用于统计展示：某个租户库不可用时跳过，平台库失败时抛出 */
    public <T> List<T> queryEachDatabase(Supplier<T> query) {
        List<T> results = new ArrayList<>();
        for (Long tenantId : scopes()) {
            try {
                results.add(TenantContext.callAs(tenantId, query));
            } catch (RuntimeException e) {
                if (TenantContext.PLATFORM_TENANT_ID.equals(tenantId)) {
                    throw e;
                }
                log.warn("Skipped the unavailable database of tenant {}", tenantId, e);
            }
        }
        return results;
    }

    /** 连接信息新增、修改、删除后立即重新读取（其他实例在 refresh-interval 内生效） */
    public void refresh(Long tenantId) {
        try {
            replace(tenantId, find(tenantId));
        } catch (RuntimeException e) {
            // 租户已删除或连接信息缺失：不再使用旧的连接，下次访问时重新读取并报错
            retire(entries.remove(tenantId));
        }
    }

    /**
     * 在当前线程中用指定的连接信息访问该租户的数据库，结束后关闭连接；其他线程不受影响。
     * 用于保存前核对数据库、迁移数据
     */
    public <T> T callWith(TenantDatabase database, Supplier<T> action) {
        try (HikariDataSource pool = open(database, false, 3)) {
            pending.set(new Entry(database, pool));
            return TenantContext.callAs(database.tenantId(), action);
        } finally {
            pending.remove();
        }
    }

    /** 建立连接池，不检查能否连接 */
    HikariDataSource open(TenantDatabase db, boolean createIfMissing, int maxSize) {
        TenantProperties.Database p = properties.getDatabase();
        String url = TenantJdbcUrl.of(platform.determineUrl(), db);
        HikariConfig c = new HikariConfig();
        c.setPoolName("lemon-tenant-" + (db.tenantId() == null ? db.name() : db.tenantId()));
        c.setDriverClassName(platform.determineDriverClassName());
        c.setJdbcUrl(createIfMissing ? TenantJdbcUrl.createIfMissing(url) : url);
        c.setUsername(db.username() == null ? platform.determineUsername() : db.username());
        c.setPassword(db.username() == null ? platform.determinePassword() : db.password());
        c.setMaximumPoolSize(maxSize);
        c.setMinimumIdle(0);
        c.setIdleTimeout(p.getIdleTimeout().toMillis());
        c.setConnectionTimeout(p.getConnectionTimeout().toMillis());
        c.setInitializationFailTimeout(-1);
        return new HikariDataSource(c);
    }

    private Entry entry(Long tenantId) {
        if (tenantId == null || TenantContext.PLATFORM_TENANT_ID.equals(tenantId) || !properties.isEnabled()) {
            return SHARED;
        }
        Entry p = pending.get();
        if (p != null && tenantId.equals(p.database().tenantId())) {
            return p;
        }
        Entry e = entries.get(tenantId);
        return e != null ? e : replace(tenantId, find(tenantId));
    }

    private TenantDatabase find(Long tenantId) {
        return provider.getObject().find(tenantId);
    }

    /** 只在内存中替换，不查询数据库；连接信息没有变化时保留原来的连接池 */
    private Entry replace(Long tenantId, TenantDatabase database) {
        return entries.compute(tenantId, (id, old) -> {
            if (old != null && Objects.equals(old.database(), database)) {
                return old;
            }
            retire(old);
            return database == null ? SHARED : new Entry(database, open(database, false, properties.getDatabase().getMaxPoolSize()));
        });
    }

    private void refreshAll() {
        for (Long tenantId : entries.keySet()) {
            try {
                replace(tenantId, find(tenantId));
            } catch (TenantNotFoundException e) {
                retire(entries.remove(tenantId));
            } catch (RuntimeException e) {
                log.warn("Failed to reload the database of tenant {}, keep using the current one", tenantId, e);
            }
        }
    }

    private void retire(Entry entry) {
        if (entry != null && entry.pool() != null) {
            background.schedule(entry.pool()::close, RETIRE_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Override
    public void destroy() {
        background.shutdownNow();
        entries.values().stream().map(Entry::pool).filter(Objects::nonNull).forEach(HikariDataSource::close);
        entries.clear();
    }
}
