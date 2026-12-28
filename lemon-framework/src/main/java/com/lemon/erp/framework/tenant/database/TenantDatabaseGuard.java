package com.lemon.erp.framework.tenant.database;

import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantTransactionScope;
import org.apache.ibatis.executor.statement.StatementHandler;

import java.sql.Connection;

/**
 * 执行 SQL 前检查事务所在的数据库就是当前租户的数据库。
 * 事务中直接用 {@code TenantContext.set} 换成另一个库的租户时，连接仍是原来的，这里报错，避免读写到错误的库
 */
public class TenantDatabaseGuard implements InnerInterceptor {

    @Override
    public void beforePrepare(StatementHandler sh, Connection connection, Integer transactionTimeout) {
        TenantTransactionScope.Transaction tx = TenantTransactionScope.current();
        if (tx != null && !tx.covers(TenantContext.get())) {
            throw new IllegalStateException("事务中切换到了使用另一个数据库的租户，应使用 TenantContext.callAs"); // i18n-ignore 内部错误，不返回给前端
        }
    }
}
