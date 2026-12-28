package com.lemon.erp.framework.tenant.database;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * SaaS 模式下按租户路由数据库；未开启时使用 Spring Boot 默认的数据源和事务管理器
 */
@Configuration
@ConditionalOnProperty(name = "lemon.tenant.enabled", havingValue = "true")
public class TenantDatabaseConfig {

    /** 包装自动配置的 dataSource（连接池配置 spring.datasource.* 仍然有效，用于平台库） */
    @Bean
    static BeanPostProcessor tenantRoutingDataSourcePostProcessor(ObjectProvider<TenantDataSources> sources) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof DataSource ds && "dataSource".equals(beanName) ? new TenantRoutingDataSource(ds, sources) : bean;
            }
        };
    }

    @Bean
    PlatformTransactionManager transactionManager(DataSource dataSource, TenantDataSources sources) {
        return new TenantTransactionManager(dataSource, sources);
    }
}
