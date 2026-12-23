package com.lemon.erp.framework.data;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Consumer;

/**
 * 仅用于唯一键冲突后需要继续读写的并发初始化。PostgreSQL 的语句失败会中止整个事务，
 * 用保存点回滚这一次插入，再由调用方处理 DuplicateKeyException。成功的写入仍随外层事务提交或回滚。
 */
@Component
public class ConcurrentInsert {

    private final TransactionTemplate nested;
    private final boolean postgresql;

    public ConcurrentInsert(PlatformTransactionManager manager, @Value("${spring.datasource.url:}") String url) {
        nested = new TransactionTemplate(manager);
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        postgresql = url.startsWith("jdbc:postgresql:");
    }

    public <T> void execute(T value, Consumer<T> insert) {
        if (postgresql && TransactionSynchronizationManager.isActualTransactionActive()) {
            nested.executeWithoutResult(status -> insert.accept(value));
        } else {
            insert.accept(value);
        }
    }
}
