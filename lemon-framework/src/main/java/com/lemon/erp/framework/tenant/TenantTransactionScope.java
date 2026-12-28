package com.lemon.erp.framework.tenant;

import java.util.function.Supplier;

/**
 * 当前线程中正在进行的事务所在的数据库。事务开始后连接已经固定，之后切换到使用另一个数据库的租户时，
 * 必须挂起当前事务、在目标库中另开一个（{@link TenantContext#callAs} 自动处理），否则 SQL 会在错误的库中执行。
 * 由 {@code TenantTransactionManager} 维护；未开启 SaaS 模式时始终为空
 */
public final class TenantTransactionScope {

    public interface Transaction {

        /** 租户的数据是否在本事务所在的数据库中 */
        boolean covers(Long tenantId);

        /** 挂起本事务，在当前租户的数据库中用独立的事务执行（先于本事务提交，本事务回滚时不会一起回滚） */
        <T> T callDetached(Supplier<T> action);
    }

    private static final ThreadLocal<Transaction> CURRENT = new ThreadLocal<>();

    private TenantTransactionScope() {
    }

    public static Transaction current() {
        return CURRENT.get();
    }

    public static void set(Transaction transaction) {
        if (transaction == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(transaction);
        }
    }
}
