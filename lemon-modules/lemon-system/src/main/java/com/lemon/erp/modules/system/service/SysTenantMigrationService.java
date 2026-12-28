package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.cache.CacheService;
import com.lemon.erp.framework.security.TokenService;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.TenantProperties;
import com.lemon.erp.framework.tenant.database.TableRows;
import com.lemon.erp.framework.tenant.database.TenantDataCopier;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.framework.tenant.database.TenantDataTransfer;
import com.lemon.erp.framework.tenant.database.TenantDatabase;
import com.lemon.erp.framework.tenant.database.TenantSchemaInstaller;
import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetGuard;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.system.dto.TenantDatabaseInfo;
import com.lemon.erp.modules.system.dto.TenantMigrationInfo;
import com.lemon.erp.modules.system.dto.TenantMigrationState;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.mapper.SysTenantMapper;
import com.lemon.erp.modules.system.model.TenantIsolation;
import com.lemon.erp.modules.system.model.TenantMigrationStatus;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 把使用共享数据库的租户迁移到独立数据库：
 * 停用租户 → 建表 → 复制数据（主键不变）→ 核对行数 → 切换 → 恢复启用。
 * <p>
 * 共享数据库中的数据只读不改，切换之前任何一步失败，租户恢复原状态继续使用共享数据库；
 * 切换后旧数据仍保留，确认无误后由平台另行清理（{@link #purge}）。
 * 需要复制的表来自各模块的 {@link TenantDataCleaner#tables()}，没有租户列的由 {@link TenantDataTransfer} 处理
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysTenantMigrationService {

    public static final String STATE_KEY = "tenant:migration:";
    private static final Duration STATE_TTL = Duration.ofDays(7);
    /** 进度超过这么久没有更新，视为执行它的实例已停止 */
    private static final Duration STALE = Duration.ofMinutes(10);
    private static final String TENANT_COLUMN = "tenant_id";
    /** 始终保存在平台库中的表（{@link SysMiniappBindings}） */
    private static final String PLATFORM_ONLY_TABLE = "sys_miniapp_user";

    private final SysTenantMapper tenantMapper;
    private final SysTenantDatabaseService databaseService;
    private final SysTenantReplicator replicator;
    private final TenantDataSources dataSources;
    private final TableRows rows;
    private final List<TenantDataCleaner> cleaners;
    private final List<TenantDataTransfer> transfers;
    private final TenantResetGuard guard;
    private final TokenService tokenService;
    private final CacheService cache;
    private final TransactionTemplate transactionTemplate;
    private final TenantProperties properties;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tenant-migration");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    public TenantMigrationInfo info(SysTenant tenant) {
        boolean residual = tenant.getIsolation() == TenantIsolation.DATABASE
                && rows.count("sys_user", TENANT_COLUMN, tenant.getId()) > 0;
        return new TenantMigrationInfo(state(tenant.getId()), residual);
    }

    /** 迁移或清理期间不能修改租户 */
    void checkNotRunning(Long tenantId) {
        TenantMigrationState s = state(tenantId);
        if (s != null && s.status().isRunning()) {
            throw new BizException("system.error.tenantMigrating");
        }
    }

    /** 检查连接信息并建表后在后台迁移，进度见 {@link #info} */
    public void start(SysTenant tenant, TenantDatabaseInfo info) {
        if (tenant.isPlatform()) {
            throw new BizException("system.error.platformTenantCannotMigrate");
        }
        if (tenant.getIsolation() == TenantIsolation.DATABASE) {
            throw new BizException("system.error.tenantAlreadyDedicated", tenant.getName());
        }
        begin(tenant.getId(), TenantMigrationStatus.PREPARING, () -> {
            TenantDatabase database = databaseService.install(info).withTenantId(tenant.getId());
            return () -> migrate(tenant, database);
        });
    }

    /** 删除共享数据库中迁移前的旧数据（后台执行），之后不能再退回共享数据库 */
    public void purge(SysTenant tenant) {
        if (tenant.getIsolation() != TenantIsolation.DATABASE) {
            throw new BizException("system.error.tenantNotDedicated", tenant.getName());
        }
        begin(tenant.getId(), TenantMigrationStatus.PURGING, () -> {
            // 租户库确实可用且有数据时才删除
            if (TenantContext.callAs(tenant.getId(), () -> rows.count("sys_user", TENANT_COLUMN, tenant.getId())) == 0) {
                throw new BizException("system.error.tenantDatabaseMismatch", tenant.getName());
            }
            return () -> purgeSource(tenant.getId());
        });
    }

    private interface Preparation {
        Runnable prepare();
    }

    /** 先在请求中检查（失败时直接提示），再在后台执行；与账套初始化互斥 */
    private void begin(Long tenantId, TenantMigrationStatus status, Preparation preparation) {
        checkNotRunning(tenantId);
        guard.begin(tenantId);
        try {
            Runnable task = preparation.prepare();
            save(tenantId, status, null, 0, null);
            executor.execute(() -> {
                try {
                    TenantContext.runAs(TenantContext.PLATFORM_TENANT_ID, task);
                    save(tenantId, TenantMigrationStatus.DONE, null, 0, null);
                } catch (RuntimeException e) {
                    log.error("Tenant {} {} failed", tenantId, status, e);
                    save(tenantId, TenantMigrationStatus.FAILED, null, 0, TenantSchemaInstaller.rootMessage(e));
                } finally {
                    guard.end(tenantId);
                }
            });
        } catch (RuntimeException e) {
            guard.end(tenantId);
            throw e;
        }
    }

    // ---------------------------------------------------------------- 后台执行

    private void migrate(SysTenant tenant, TenantDatabase database) {
        Long id = tenant.getId();
        EnableStatus status = tenant.getStatus();
        long[] total = {0};
        try {
            // 停用后不能登录、不执行定时任务；已登录的会话立即失效，再等正在处理的请求结束
            setStatus(id, EnableStatus.DISABLED);
            tokenService.kickTenant(id);
            pause(properties.getDatabase().getQuiesceTime());
            TenantDataCopier copier = new TenantDataCopier(id, rows, (table, n) -> {
                total[0] += n;
                save(id, TenantMigrationStatus.COPYING, table, total[0], null);
            });
            dataSources.callWith(database, () -> {
                databaseService.migrate(id);
                copy(copier);
                copier.verify();
                // 在租户的数据之后写入：平台的字典数据使用新的主键，不占用租户数据的主键
                replicator.replicate(id);
                return null;
            });
            transactionTemplate.executeWithoutResult(s -> {
                databaseService.insert(id, database);
                tenantMapper.update(Wrappers.<SysTenant>lambdaUpdate().set(SysTenant::getIsolation, TenantIsolation.DATABASE)
                        .eq(SysTenant::getId, id));
            });
            dataSources.refresh(id);
        } catch (RuntimeException e) {
            setStatus(id, status);
            throw e;
        }
        // 等其他实例都使用新的数据库后才能启用，否则会写入共享数据库
        save(id, TenantMigrationStatus.SWITCHING, null, total[0], null);
        pause(properties.getDatabase().settleTime());
        setStatus(id, status);
        log.info("Tenant {} migrated to its own database, {} rows", id, total[0]);
    }

    private void copy(TenantDataCopier copier) {
        for (String table : tables()) {
            boolean hasId = rows.hasColumn(table, "id");
            copier.copyTable(table, TENANT_COLUMN, copier.tenantId(), hasId ? "id" : null);
            if (hasId) {
                TenantContext.runAs(copier.tenantId(), () -> rows.resetSequence(table));
            }
        }
        transfers.forEach(t -> t.copy(copier));
    }

    private void purgeSource(Long tenantId) {
        TenantDataCopier copier = new TenantDataCopier(tenantId, rows, (table, n) -> {
        });
        transfers.forEach(t -> t.purge(copier));
        for (String table : tables()) {
            // 用户表最后删除：它表示还有旧数据，中途失败时可以重新执行
            if (!"sys_user".equals(table)) {
                save(tenantId, TenantMigrationStatus.PURGING, table, 0, null);
                copier.purgeTable(table, TENANT_COLUMN, tenantId);
            }
        }
        copier.purgeTable("sys_user", TENANT_COLUMN, tenantId);
    }

    private List<String> tables() {
        return cleaners.stream().flatMap(c -> c.tables().stream()).map(TenantTable::name)
                .filter(t -> !PLATFORM_ONLY_TABLE.equals(t)).toList();
    }

    private void setStatus(Long tenantId, EnableStatus status) {
        tenantMapper.update(Wrappers.<SysTenant>lambdaUpdate().set(SysTenant::getStatus, status).eq(SysTenant::getId, tenantId));
    }

    private static void pause(Duration time) {
        try {
            Thread.sleep(time.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", e);
        }
    }

    // ---------------------------------------------------------------- 进度

    private TenantMigrationState state(Long tenantId) {
        TenantMigrationState s = cache.get(STATE_KEY + tenantId, TenantMigrationState.class);
        if (s != null && s.status().isRunning() && System.currentTimeMillis() - s.updatedAt() > STALE.toMillis()) {
            return new TenantMigrationState(TenantMigrationStatus.FAILED, s.table(), s.rows(), "Interrupted", s.updatedAt());
        }
        return s;
    }

    private void save(Long tenantId, TenantMigrationStatus status, String table, long count, String message) {
        cache.set(STATE_KEY + tenantId, new TenantMigrationState(status, table, count, message, System.currentTimeMillis()), STATE_TTL);
    }
}
