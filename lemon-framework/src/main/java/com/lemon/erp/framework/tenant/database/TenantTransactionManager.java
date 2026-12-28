package com.lemon.erp.framework.tenant.database;

import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantTransactionScope;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.function.Supplier;

/**
 * 记录每个事务所在的数据库（{@link TenantTransactionScope}）。一个事务只涉及一个数据库，没有跨库的分布式事务
 */
class TenantTransactionManager extends JdbcTransactionManager {

    private final transient TenantDataSources sources;

    TenantTransactionManager(DataSource dataSource, TenantDataSources sources) {
        super(dataSource);
        this.sources = sources;
    }

    private record Suspended(Object resources, TenantTransactionScope.Transaction scope) {
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        Long database = sources.databaseOf(TenantContext.currentOrPlatform());
        super.doBegin(transaction, definition);
        TenantTransactionScope.set(new Scope(database));
    }

    @Override
    protected Object doSuspend(Object transaction) {
        Suspended suspended = new Suspended(super.doSuspend(transaction), TenantTransactionScope.current());
        TenantTransactionScope.set(null);
        return suspended;
    }

    @Override
    protected void doResume(Object transaction, Object suspendedResources) {
        Suspended suspended = (Suspended) suspendedResources;
        super.doResume(transaction, suspended.resources());
        TenantTransactionScope.set(suspended.scope());
    }

    @Override
    protected void doCleanupAfterCompletion(Object transaction) {
        TenantTransactionScope.set(null);
        super.doCleanupAfterCompletion(transaction);
    }

    private final class Scope implements TenantTransactionScope.Transaction {

        private final Long database;

        private Scope(Long database) {
            this.database = database;
        }

        @Override
        public boolean covers(Long tenantId) {
            return database.equals(sources.databaseOf(tenantId));
        }

        @Override
        public <T> T callDetached(Supplier<T> action) {
            TransactionTemplate template = new TransactionTemplate(TenantTransactionManager.this);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            return template.execute(status -> action.get());
        }
    }
}
