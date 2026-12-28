package com.lemon.erp.framework.config;

import com.baomidou.mybatisplus.autoconfigure.ConfigurationCustomizer;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusPropertiesCustomizer;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.TenantLineInnerInterceptor;
import com.lemon.erp.framework.data.SearchKeys;
import com.lemon.erp.framework.data.Searchable;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.LazyDataPermissionInterceptor;
import com.lemon.erp.framework.tenant.LemonTenantLineHandler;
import com.lemon.erp.framework.tenant.TenantProperties;
import com.lemon.erp.framework.tenant.database.TenantDatabaseGuard;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.SqlCommandType;
import org.apache.ibatis.mapping.VendorDatabaseIdProvider;
import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.type.BooleanTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Properties;

@Configuration
public class MybatisPlusConfig {

    public static final long MAX_PAGE_SIZE = 500L;
    private static final String CREATE_BY = "createBy";

    private final boolean postgresql;

    public MybatisPlusConfig(@Value("${spring.datasource.url:}") String url) {
        this.postgresql = url.startsWith("jdbc:postgresql:");
    }

    @Bean
    public ConfigurationCustomizer booleanColumns() {
        return configuration -> {
            // 业务表的开关列用 0/1，PostgreSQL 不支持 BOOLEAN 和 SMALLINT 隐式转换。
            if (postgresql) {
                BooleanTypeHandler handler = new BooleanTypeHandler() {
                    @Override
                    public void setNonNullParameter(PreparedStatement ps, int i, Boolean value, JdbcType jdbcType)
                            throws SQLException {
                        ps.setShort(i, (short) (value ? 1 : 0));
                    }
                };
                configuration.getTypeHandlerRegistry().register(Boolean.class, handler);
                configuration.getTypeHandlerRegistry().register(boolean.class, handler);
            }
        };
    }

    @Bean
    public MybatisPlusPropertiesCustomizer columnQuoting() {
        return properties -> {
            // PostgreSQL 的 FREEZE 是保留字，自动生成的列名统一使用标识符引号。
            if (postgresql) {
                properties.getGlobalConfig().getDbConfig().setColumnFormat("\"%s\"");
            }
        };
    }

    // 仅对无法共用的语句选择 PostgreSQL 版本，MySQL 和 H2 继续使用默认语句。
    @Bean
    public DatabaseIdProvider databaseIdProvider() {
        Properties dialects = new Properties();
        dialects.setProperty("PostgreSQL", "postgresql");
        VendorDatabaseIdProvider provider = new VendorDatabaseIdProvider();
        provider.setProperties(dialects);
        return provider;
    }

    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor(TenantProperties tenantProperties) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        // SaaS 模式：租户条件最先追加，数据权限、分页 count、防全表更新都基于带租户条件的 SQL
        if (tenantProperties.isEnabled()) {
            interceptor.addInnerInterceptor(new TenantDatabaseGuard());
            interceptor.addInnerInterceptor(new TenantLineInnerInterceptor(
                    new LemonTenantLineHandler(tenantProperties.getIgnoreTables())));
        }
        // 数据权限必须在分页之前，分页 count 才会带上数据权限条件
        interceptor.addInnerInterceptor(new LazyDataPermissionInterceptor());
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor();
        // 单页最多 500 条，防止 size 传超大值一次拉全表
        pagination.setMaxLimit(MAX_PAGE_SIZE);
        interceptor.addInnerInterceptor(pagination);
        // 拦截不带 WHERE 的 UPDATE / DELETE，防止误操作全表；清空日志请用 XML 中的 TRUNCATE
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());
        interceptor.addInnerInterceptor(new CreateByInnerInterceptor());
        return interceptor;
    }

    /**
     * 自动填充 createTime / updateTime
     */
    @Bean
    public MetaObjectHandler metaObjectHandler() {
        return new MetaObjectHandler() {
            @Override
            public void insertFill(MetaObject metaObject) {
                LocalDateTime now = LocalDateTime.now();
                strictInsertFill(metaObject, "createTime", LocalDateTime.class, now);
                strictInsertFill(metaObject, "updateTime", LocalDateTime.class, now);
            }

            @Override
            public void updateFill(MetaObject metaObject) {
                strictUpdateFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
            }
        };
    }

    /**
     * 制单人：插入实体时 createBy 字段未赋值则填当前登录用户（定时任务等没有登录用户时保持为空）；
     * 同时给有检索列的实体（{@link Searchable}）计算 searchKey。
     * 不能放在 MetaObjectHandler.insertFill 中：没有 {@code @TableField(fill = ...)} 的字段，INSERT 语句按
     * {@code <if test="createBy != null">} 在填充之前就已生成，填充的值不会写入数据库；这里在生成 SQL 之前赋值
     */
    static class CreateByInnerInterceptor implements InnerInterceptor {

        @Override
        public void beforeUpdate(Executor executor, MappedStatement ms, Object parameter) {
            if (ms.getSqlCommandType() != SqlCommandType.INSERT || parameter == null || parameter instanceof Map) {
                return;
            }
            // 检索列：插入时按编码、名称等计算（修改后由 Service 刷新，见 Searchable）
            if (parameter instanceof Searchable searchable && searchable.getSearchKey() == null) {
                searchable.setSearchKey(SearchKeys.of(searchable));
            }
            MetaObject metaObject = ms.getConfiguration().newMetaObject(parameter);
            if (metaObject.hasSetter(CREATE_BY) && metaObject.getValue(CREATE_BY) == null) {
                Long userId = SecurityUtils.getUserIdOrNull();
                if (userId != null) {
                    metaObject.setValue(CREATE_BY, userId);
                }
            }
        }
    }
}
