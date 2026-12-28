package com.lemon.erp.modules.system.service;

import com.lemon.erp.framework.security.TokenService;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.mapper.SysTenantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 保持租户独立数据库与平台一致：启动时升级流程引擎的表，平台的菜单、字典、套餐修改后立即同步。
 * 某个租户库不可用时只记录日志，不影响其他租户；定时对账补上失败的同步，也可以在租户管理中手动同步
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysTenantSyncService {

    private final TenantDataSources dataSources;
    private final SysTenantDatabaseService databaseService;
    private final SysTenantReplicator replicator;
    private final SysTenantOrganization organization;
    private final SysTenantLookup lookup;
    private final SysTenantMapper tenantMapper;
    private final TokenService tokenService;
    /** 已有排队的同步时，之后的修改由它一并处理 */
    private final AtomicBoolean queued = new AtomicBoolean();
    private final Object running = new Object();

    /** 同步一个租户：平台数据的副本、角色的菜单（以套餐为上限），可重复执行 */
    public void sync(Long tenantId) {
        SysTenant tenant = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> tenantMapper.selectById(tenantId));
        if (tenant == null) {
            return;
        }
        replicator.replicate(tenantId);
        Set<Long> menuIds = lookup.packageMenuIds(tenant.getPackageId());
        TenantContext.runAs(tenantId, () -> organization.syncMenus(tenantId, menuIds));
        // 副本更新之前加载的权限是旧的
        tokenService.evictAllLoginUsers();
    }

    @Order(Ordered.HIGHEST_PRECEDENCE)
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        for (Long tenantId : dataSources.dedicatedTenantIds()) {
            attempt(tenantId, () -> {
                databaseService.migrate(tenantId);
                sync(tenantId);
            });
        }
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPlatformDataChanged(PlatformDataChangedEvent event) {
        if (queued.compareAndSet(false, true)) {
            synchronized (running) {
                // 先清除标记再读取：之后的修改会重新排队，不会遗漏
                queued.set(false);
                syncAll();
            }
        }
    }

    @Scheduled(initialDelayString = "${lemon.tenant.database.sync-interval:10m}", fixedDelayString = "${lemon.tenant.database.sync-interval:10m}")
    public void reconcile() {
        syncAll();
    }

    private void syncAll() {
        dataSources.dedicatedTenantIds().forEach(tenantId -> attempt(tenantId, () -> sync(tenantId)));
    }

    private static void attempt(Long tenantId, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.error("Failed to synchronize the database of tenant {}, check its connection and whether the upgrade scripts were applied",
                    tenantId, e);
        }
    }
}
