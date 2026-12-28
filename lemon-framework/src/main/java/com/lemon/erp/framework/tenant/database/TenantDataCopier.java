package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.tenant.TenantContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 一次租户迁移：从共享库（平台租户所在的库）读取，写入租户的独立数据库，主键不变。
 * 只读取本租户的数据，不修改共享库；清理旧数据是单独的一步（{@code purge*}）
 */
public class TenantDataCopier {

    private static final int DELETE_BATCH = 2000;

    /** 迁移进度 */
    public interface Progress {
        void copied(String table, int rows);
    }

    private record Copied(String table, String column, Object value) {
    }

    private final Long tenantId;
    private final TableRows rows;
    private final Progress progress;
    private final List<Copied> copied = new ArrayList<>();

    public TenantDataCopier(Long tenantId, TableRows rows, Progress progress) {
        this.tenantId = tenantId;
        this.rows = rows;
        this.progress = progress;
    }

    public Long tenantId() {
        return tenantId;
    }

    /** 在共享库中执行 */
    public <T> T inSource(Supplier<T> action) {
        return TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, action);
    }

    private void inTarget(Runnable action) {
        TenantContext.runAs(tenantId, action);
    }

    /** 复制 column = value 的全部行；key 为单列主键，没有时传 null（一次读取，只用于小表） */
    public void copyTable(String table, String column, Object value, String key) {
        copyTable(table, column, value, key, page -> {
        });
    }

    /** @param afterPage 每批写入后调用，用于复制从属的行 */
    public void copyTable(String table, String column, Object value, String key, Consumer<List<Map<String, Object>>> afterPage) {
        forEachPage(table, column, value, key, page -> {
            write(table, page);
            afterPage.accept(page);
        });
        copied.add(new Copied(table, column, value));
    }

    /** 分批读取共享库中 column = value 的行 */
    public void forEachPage(String table, String column, Object value, String key, Consumer<List<Map<String, Object>>> action) {
        Object after = null;
        while (true) {
            Object from = after;
            List<Map<String, Object>> page = inSource(() -> key == null ? rows.select(table, column, value)
                    : rows.selectPage(table, column, value, key, from));
            if (!page.isEmpty()) {
                action.accept(page);
            }
            if (key == null || page.size() < TableRows.BATCH) {
                return;
            }
            after = page.get(page.size() - 1).get(key.toLowerCase(Locale.ROOT));
        }
    }

    public List<Map<String, Object>> read(String table, String column, Collection<?> values) {
        return values.isEmpty() ? List.of() : inSource(() -> rows.selectIn(table, column, values));
    }

    public void write(String table, List<Map<String, Object>> data) {
        if (!data.isEmpty()) {
            inTarget(() -> rows.insert(table, data));
            progress.copied(table, data.size());
        }
    }

    public void copyIn(String table, String column, Collection<?> values) {
        write(table, read(table, column, values));
    }

    /** 复制完成后再次比较两个库的行数：迁移期间仍有写入（没有等到的请求）时失败，不切换 */
    public void verify() {
        for (Copied c : copied) {
            long source = inSource(() -> rows.count(c.table(), c.column(), c.value()));
            long target = TenantContext.callAs(tenantId, () -> rows.count(c.table(), c.column(), c.value()));
            if (source != target) {
                throw new BizException("framework.error.tenantTransferMismatch", c.table(), source, target);
            }
        }
    }

    public void purgeTable(String table, String column, Object value) {
        inSource(() -> {
            rows.deleteInBatches(table, column, value, DELETE_BATCH);
            return null;
        });
    }

    public void purgeIn(String table, String column, Collection<?> values) {
        if (!values.isEmpty()) {
            inSource(() -> {
                rows.deleteIn(table, column, values);
                return null;
            });
        }
    }
}
