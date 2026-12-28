package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.crypto.SecretCipher;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantProperties;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.framework.tenant.database.TenantDatabase;
import com.lemon.erp.framework.tenant.database.TenantDatabaseMigration;
import com.lemon.erp.framework.tenant.database.TenantDatabaseProvider;
import com.lemon.erp.framework.tenant.database.TenantNotFoundException;
import com.lemon.erp.framework.tenant.database.TenantSchemaInstaller;
import com.lemon.erp.modules.system.dto.TenantDatabaseInfo;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.entity.SysTenantDatabase;
import com.lemon.erp.modules.system.mapper.SysTenantDatabaseMapper;
import com.lemon.erp.modules.system.mapper.SysTenantMapper;
import com.lemon.erp.modules.system.model.TenantIsolation;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 租户的独立数据库：连接信息的保存、校验，建表和升级
 */
@Service
@RequiredArgsConstructor
public class SysTenantDatabaseService implements TenantDatabaseProvider {

    private final SysTenantDatabaseMapper databaseMapper;
    private final SysTenantMapper tenantMapper;
    private final SecretCipher secretCipher;
    private final TenantDataSources dataSources;
    private final TenantSchemaInstaller schemaInstaller;
    private final List<TenantDatabaseMigration> migrations;
    private final TenantProperties properties;

    // ---------------------------------------------------------------- TenantDatabaseProvider

    @Override
    public TenantDatabase find(Long tenantId) {
        return TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> {
            SysTenantDatabase d = databaseMapper.selectById(tenantId);
            if (d != null) {
                return toDatabase(d);
            }
            SysTenant tenant = tenantMapper.selectById(tenantId);
            if (tenant == null) {
                throw new TenantNotFoundException(tenantId);
            }
            if (tenant.getIsolation() == TenantIsolation.DATABASE) {
                throw new IllegalStateException("租户 " + tenantId + " 缺少独立数据库的连接信息（sys_tenant_database）"); // i18n-ignore 内部错误，不返回给前端
            }
            return null;
        });
    }

    @Override
    public List<Long> dedicatedTenantIds() {
        return TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> tenantMapper.selectList(Wrappers.<SysTenant>lambdaQuery()
                .select(SysTenant::getId).eq(SysTenant::getIsolation, TenantIsolation.DATABASE).orderByAsc(SysTenant::getId))
                .stream().map(SysTenant::getId).toList());
    }

    private TenantDatabase toDatabase(SysTenantDatabase d) {
        String password = null;
        if (StringUtils.hasText(d.getPassword())) {
            password = secretCipher.decrypt(d.getPassword());
            if (password == null) {
                throw new IllegalStateException("租户 " + d.getId() + " 的数据库密码无法解密，加密密钥（lemon.secret-key）可能已更换"); // i18n-ignore 内部错误
            }
        }
        return new TenantDatabase(d.getId(), StringUtils.hasText(d.getHost()) ? d.getHost() : null,
                d.getPort() == null || d.getPort() == 0 ? null : d.getPort(), d.getDbName(), d.getUsername(), password);
    }

    // ---------------------------------------------------------------- 开通

    /** 检查填写的连接信息并在空库中建表（事务之外） */
    TenantDatabase install(TenantDatabaseInfo info) {
        if (info == null || !StringUtils.hasText(info.getName())) {
            throw new BizException("system.error.tenantDatabaseRequired");
        }
        TenantDatabase database = normalize(null, info, null);
        checkUnique(database);
        schemaInstaller.install(database);
        return database;
    }

    void insert(Long tenantId, TenantDatabase database) {
        SysTenantDatabase d = toEntity(tenantId, database);
        d.setCreateTime(LocalDateTime.now());
        databaseMapper.insert(d);
    }

    /** 开通失败时删除登记的连接信息 */
    void remove(Long tenantId) {
        databaseMapper.deleteById(tenantId);
    }

    /** 建立 / 升级不在 init.sql 中的表（流程引擎） */
    void migrate(Long tenantId) {
        TenantContext.runAs(tenantId, () -> migrations.forEach(TenantDatabaseMigration::migrate));
    }

    // ---------------------------------------------------------------- 页面

    /** 连接信息（不含密码），共享数据库的租户返回 null */
    TenantDatabaseInfo info(Long tenantId) {
        SysTenantDatabase d = databaseMapper.selectById(tenantId);
        if (d == null) {
            return null;
        }
        TenantDatabaseInfo info = new TenantDatabaseInfo();
        info.setHost(StringUtils.hasText(d.getHost()) ? d.getHost() : null);
        info.setPort(d.getPort() == null || d.getPort() == 0 ? null : d.getPort());
        info.setName(d.getDbName());
        info.setUsername(d.getUsername());
        return info;
    }

    /**
     * 修改连接信息（数据库迁移到其他服务器、更换密码）：只改连接，不搬数据。
     * 先用新的连接信息确认库中就是这个租户的数据，再保存
     */
    void update(SysTenant tenant, TenantDatabaseInfo info) {
        SysTenantDatabase old = databaseMapper.selectById(tenant.getId());
        if (old == null) {
            throw new BizException("system.error.tenantNotDedicated", tenant.getName());
        }
        TenantDatabase database = normalize(tenant.getId(), info, old);
        checkUnique(database);
        if (!database.sameAddress(toDatabase(old)) && tenant.getStatus() == EnableStatus.ENABLED) {
            // 各实例换用新连接有先后，期间写入会分散在两个库
            throw new BizException("system.error.tenantDatabaseMoveNeedsDisabled");
        }
        boolean matches;
        try {
            matches = dataSources.callWith(database, () -> isDatabaseOf(tenant.getId()));
        } catch (BizException e) {
            throw e;
        } catch (BadSqlGrammarException e) {
            // 能连接但没有租户表：不是本系统的租户库
            matches = false;
        } catch (RuntimeException e) {
            throw new BizException("framework.error.tenantDatabaseConnectFailed", TenantSchemaInstaller.rootMessage(e));
        }
        if (!matches) {
            throw new BizException("system.error.tenantDatabaseMismatch", tenant.getName());
        }
        SysTenantDatabase d = toEntity(tenant.getId(), database);
        databaseMapper.update(Wrappers.<SysTenantDatabase>lambdaUpdate()
                .set(SysTenantDatabase::getHost, d.getHost())
                .set(SysTenantDatabase::getPort, d.getPort())
                .set(SysTenantDatabase::getDbName, d.getDbName())
                .set(SysTenantDatabase::getUsername, d.getUsername())
                .set(SysTenantDatabase::getPassword, d.getPassword())
                .set(SysTenantDatabase::getUpdateTime, d.getUpdateTime())
                .eq(SysTenantDatabase::getId, d.getId()));
        dataSources.refresh(tenant.getId());
    }

    /** 当前连接的库是否就是该租户的独立数据库：只有本租户的记录，没有平台租户（平台库、其他租户的库都不符合） */
    private boolean isDatabaseOf(Long tenantId) {
        return tenantMapper.selectById(tenantId) != null && tenantMapper.selectById(TenantContext.PLATFORM_TENANT_ID) == null;
    }

    /** 启用租户前检查：连接信息修改后，要等所有实例都已使用新的连接 */
    void checkSettled(Long tenantId) {
        SysTenantDatabase d = databaseMapper.selectById(tenantId);
        if (d == null || d.getUpdateTime() == null) {
            return;
        }
        long seconds = Duration.between(LocalDateTime.now(), d.getUpdateTime().plus(properties.getDatabase().settleTime())).toSeconds();
        if (seconds > 0) {
            throw new BizException("system.error.tenantDatabaseNotSettled", seconds + 1);
        }
    }

    // ---------------------------------------------------------------- 内部

    private TenantDatabase normalize(Long tenantId, TenantDatabaseInfo info, SysTenantDatabase old) {
        String host = trim(info.getHost());
        Integer port = host == null ? null : info.getPort();
        String username = trim(info.getUsername());
        if (host != null && username == null) {
            // 平台库的账号密码只用于平台库所在的服务器，不发送到其他地址
            throw new BizException("system.error.tenantDatabaseUsernameRequired");
        }
        String password = StringUtils.hasText(info.getPassword()) ? info.getPassword() : null;
        if (username == null) {
            password = null;
        } else if (password == null) {
            // 账号和服务器都没有变化时才沿用已保存的密码，避免把密码发送到另一台服务器
            TenantDatabase saved = old == null ? null : toDatabase(old);
            if (saved == null || !username.equals(saved.username()) || !Objects.equals(host, saved.host())
                    || !Objects.equals(port, saved.port())) {
                throw new BizException("system.error.tenantDatabasePasswordRequired");
            }
            password = saved.password();
        }
        return new TenantDatabase(tenantId, host, port, info.getName().trim(), username, password);
    }

    private void checkUnique(TenantDatabase database) {
        SysTenantDatabase d = toEntity(database.tenantId(), database);
        if (databaseMapper.exists(Wrappers.<SysTenantDatabase>lambdaQuery().eq(SysTenantDatabase::getHost, d.getHost())
                .eq(SysTenantDatabase::getPort, d.getPort()).eq(SysTenantDatabase::getDbName, d.getDbName())
                .ne(database.tenantId() != null, SysTenantDatabase::getId, database.tenantId()))) {
            throw new BizException("system.error.tenantDatabaseUsed");
        }
    }

    private SysTenantDatabase toEntity(Long tenantId, TenantDatabase database) {
        SysTenantDatabase d = new SysTenantDatabase();
        d.setId(tenantId);
        d.setHost(database.host() == null ? "" : database.host());
        d.setPort(database.port() == null ? 0 : database.port());
        d.setDbName(database.name());
        d.setUsername(database.username());
        d.setPassword(database.password() == null ? null : secretCipher.encrypt(database.password()));
        d.setUpdateTime(LocalDateTime.now());
        return d;
    }

    private static String trim(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
