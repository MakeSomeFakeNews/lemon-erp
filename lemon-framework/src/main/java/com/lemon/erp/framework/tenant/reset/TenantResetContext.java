package com.lemon.erp.framework.tenant.reset;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 一次账套初始化的上下文：范围、租户、各表删除的行数。
 * 整表删除按批（{@link #BATCH} 行）执行，每批单独提交：大表不会长时间锁表、撑大回滚段；
 * 中途失败时已删除的不恢复，重新执行即可继续（删除是幂等的）
 */
public class TenantResetContext {

    /** 每批删除的行数 */
    public static final int BATCH = 2000;

    private static final Pattern TABLE_NAME = Pattern.compile("[a-z][a-z0-9_]{0,63}");

    private final Runnable beforeBatch;
    private final TenantResetScope scope;
    private final Long tenantId;
    private final Set<String> masterRecordTypes;
    private final Map<String, Long> deleted = new LinkedHashMap<>();

    public TenantResetContext(TenantResetScope scope, Long tenantId, Set<String> masterRecordTypes) {
        this(scope, tenantId, masterRecordTypes, () -> {});
    }

    public TenantResetContext(TenantResetScope scope, Long tenantId, Set<String> masterRecordTypes, Runnable beforeBatch) {
        this.beforeBatch = beforeBatch;
        this.scope = scope;
        this.tenantId = tenantId;
        this.masterRecordTypes = Set.copyOf(masterRecordTypes);
    }

    public TenantResetScope scope() {
        return scope;
    }

    public boolean isAll() {
        return scope == TenantResetScope.ALL;
    }

    public Long tenantId() {
        return tenantId;
    }

    /** 各模块声明的基础资料业务类型（附件、变更历史、自定义字段值在 BUSINESS 范围中保留这些） */
    public Set<String> masterRecordTypes() {
        return masterRecordTypes;
    }

    /** 表名 → 删除的行数（只含删除了数据的表） */
    public Map<String, Long> deleted() {
        return deleted;
    }

    /** 删除模块中按当前范围应全部删除的表 */
    public void deleteTables(TenantDataCleaner cleaner, TenantDataMapper mapper) {
        for (TenantTable table : cleaner.tables()) {
            if (table.clearedIn(scope)) {
                deleteAll(mapper, table.name());
            }
        }
    }

    /** 分批删除一张表中本租户的全部行 */
    public void deleteAll(TenantDataMapper mapper, String table) {
        if (!TABLE_NAME.matcher(table).matches()) {
            throw new IllegalArgumentException("Illegal table name: " + table);
        }
        int n;
        do {
            beforeBatch.run();
            n = mapper.deleteTenantRows(table, tenantId, BATCH);
            count(table, n);
        } while (n >= BATCH);
    }

    /** 记录按条件删除的行数（模块自行处理 CUSTOM 表时调用） */
    public void count(String table, long rows) {
        if (rows > 0) {
            deleted.merge(table, rows, Long::sum);
        }
    }
}
