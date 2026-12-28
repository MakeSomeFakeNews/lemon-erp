package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.spring.service.impl.ServiceImpl;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.security.TokenService;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.framework.tenant.database.TenantDatabase;
import com.lemon.erp.framework.tenant.database.TenantSchemaInstaller;
import com.lemon.erp.modules.system.dto.TenantAccountCount;
import com.lemon.erp.modules.system.dto.TenantDatabaseInfo;
import com.lemon.erp.modules.system.dto.TenantMigrationInfo;
import com.lemon.erp.modules.system.entity.SysTenant;
import com.lemon.erp.modules.system.entity.SysTenantPackage;
import com.lemon.erp.modules.system.entity.SysUser;
import com.lemon.erp.modules.system.mapper.SysTenantMapper;
import com.lemon.erp.modules.system.mapper.SysTenantPackageMapper;
import com.lemon.erp.modules.system.mapper.SysUserMapper;
import com.lemon.erp.modules.system.model.TenantIsolation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
/**
 * 租户管理（SaaS 模式）：租户资料、开通、停用、删除。租户 1 是平台租户，不受套餐限制、不能停用删除。
 * 组织与角色见 {@link SysTenantOrganization}，独立数据库的连接见 {@link SysTenantDatabaseService}、
 * 同步见 {@link SysTenantSyncService}、迁移见 {@link SysTenantMigrationService}
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysTenantService extends ServiceImpl<SysTenantMapper, SysTenant> {

    private final SysTenantLookup lookup;
    private final SysFeatureService featureService;
    private final SysTenantPackageMapper packageMapper;
    private final SysUserMapper userMapper;
    private final PasswordPolicy passwordPolicy;
    private final TokenService tokenService;
    private final SysTenantOrganization organization;
    private final SysTenantSyncService syncService;
    private final SysTenantMigrationService migrationService;
    private final SysTenantDatabaseService databaseService;
    private final SysTenantReplicator replicator;
    private final TenantDataSources dataSources;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher publisher;
    private final AsyncTaskExecutor applicationTaskExecutor;

    public PageResult<SysTenant> page(long current, long size, String name, EnableStatus status) {
        requireEnabled();
        Page<SysTenant> page = page(Page.of(current, size), Wrappers.<SysTenant>lambdaQuery()
                .like(StringUtils.hasText(name), SysTenant::getName, name)
                .eq(status != null, SysTenant::getStatus, status)
                .orderByAsc(SysTenant::getId));
        fill(page.getRecords());
        return PageResult.of(page);
    }

    public SysTenant detail(Long id) {
        requireEnabled();
        SysTenant tenant = getExisting(id);
        fill(List.of(tenant));
        if (tenant.getAdminUserId() != null) {
            SysUser admin = readTenant(tenant, () -> userMapper.selectById(tenant.getAdminUserId()));
            tenant.setAdminUsername(admin == null ? null : admin.getUsername());
        }
        tenant.setDatabase(databaseService.info(id));
        return tenant;
    }

    /**
     * 开通租户。共享数据库的在一个事务中完成；独立数据库的跨两个库，先建表，再登记为停用的租户，
     * 初始化成功后才启用，失败时删除登记（租户库中已建的表需要手工清理，程序不删除任何库表）
     */
    public void create(SysTenant tenant) {
        requireEnabled();
        if (tenant.getIsolation() == TenantIsolation.DATABASE) {
            createDedicated(tenant);
        } else {
            tenant.setIsolation(TenantIsolation.SHARED);
            transactionTemplate.executeWithoutResult(status -> {
                Set<Long> menuIds = register(tenant);
                Long adminUserId = TenantContext.callAs(tenant.getId(), () -> organization.initialize(tenant, menuIds));
                activate(tenant.getId(), adminUserId, tenant.getStatus());
            });
        }
    }

    private void createDedicated(SysTenant tenant) {
        // 建表耗时较长，先检查其他输入
        checkNameUnique(tenant);
        passwordPolicy.check(tenant.getAdminPassword());
        if (tenant.getMenuIds() == null || tenant.getMenuIds().isEmpty() || tenant.getPackageId() != null) {
            checkPackage(tenant.getPackageId());
        }
        TenantDatabase database = databaseService.install(tenant.getDatabase());
        EnableStatus status = tenant.getStatus() == null ? EnableStatus.ENABLED : tenant.getStatus();
        tenant.setStatus(EnableStatus.DISABLED);
        Set<Long> menuIds = transactionTemplate.execute(s -> {
            Set<Long> ids = register(tenant);
            databaseService.insert(tenant.getId(), database);
            return ids;
        });
        Long id = tenant.getId();
        try {
            dataSources.refresh(id);
            databaseService.migrate(id);
            replicator.replicate(id);
            Long adminUserId = TenantContext.callAs(id, () -> transactionTemplate.execute(s -> organization.initialize(tenant, menuIds)));
            activate(id, adminUserId, status);
        } catch (RuntimeException e) {
            log.error("Failed to initialize the database of tenant {}", tenant.getName(), e);
            transactionTemplate.executeWithoutResult(s -> {
                removeById(id);
                databaseService.remove(id);
            });
            dataSources.refresh(id);
            throw e instanceof BizException ? e
                    : new BizException("system.error.tenantDatabaseInitFailed", TenantSchemaInstaller.rootMessage(e));
        }
        publisher.publishEvent(new PlatformDataChangedEvent());
    }

    /** 检查输入、确定套餐并保存租户记录，返回套餐的菜单 */
    private Set<Long> register(SysTenant tenant) {
        checkNameUnique(tenant);
        // 按功能模块开通：匹配菜单相同的套餐，没有时新建
        if (tenant.getPackageId() == null && tenant.getMenuIds() != null && !tenant.getMenuIds().isEmpty()) {
            tenant.setPackageId(featureService.resolvePackage(tenant.getTemplateName(), tenant.getName(), tenant.getMenuIds()));
        }
        Set<Long> menuIds = lookup.packageMenuIds(checkPackage(tenant.getPackageId()).getId());
        passwordPolicy.check(tenant.getAdminPassword());
        tenant.setId(null);
        tenant.setAdminUserId(null);
        if (tenant.getStatus() == null) tenant.setStatus(EnableStatus.ENABLED);
        save(tenant);
        return menuIds;
    }

    private void activate(Long tenantId, Long adminUserId, EnableStatus status) {
        update(Wrappers.<SysTenant>lambdaUpdate().set(SysTenant::getAdminUserId, adminUserId)
                .set(SysTenant::getStatus, status).eq(SysTenant::getId, tenantId));
    }

    /** 修改独立数据库的连接信息 */
    public void updateDatabase(Long id, TenantDatabaseInfo info) {
        requireEnabled();
        migrationService.checkNotRunning(id);
        databaseService.update(getExisting(id), info);
    }

    /** 从共享数据库迁移到独立数据库（后台执行） */
    public void migrate(Long id, TenantDatabaseInfo info) {
        requireEnabled();
        migrationService.start(getExisting(id), info);
    }

    public TenantMigrationInfo migration(Long id) {
        requireEnabled();
        return migrationService.info(getExisting(id));
    }

    /** 迁移完成后清理共享数据库中的旧数据（后台执行） */
    public void purgeMigrated(Long id) {
        requireEnabled();
        migrationService.purge(getExisting(id));
    }

    /** 立即把平台数据同步到租户的独立数据库（之前同步失败、数据库恢复之后） */
    public void sync(Long id) {
        requireEnabled();
        SysTenant tenant = getExisting(id);
        if (tenant.getIsolation() != TenantIsolation.DATABASE) {
            throw new BizException("system.error.tenantNotDedicated", tenant.getName());
        }
        try {
            databaseService.migrate(id);
            syncService.sync(id);
        } catch (RuntimeException e) {
            log.warn("Failed to synchronize the database of tenant {}", id, e);
            throw new BizException("system.error.tenantDatabaseSyncFailed", tenant.getName(), TenantSchemaInstaller.rootMessage(e));
        }
        tokenService.evictAllLoginUsers();
    }

    @Transactional
    public void update(SysTenant tenant) {
        requireEnabled();
        SysTenant old = getExisting(tenant.getId());
        migrationService.checkNotRunning(tenant.getId());
        checkNameUnique(tenant);
        if (old.isPlatform()) {
            // 平台租户不受套餐、到期时间、账号数限制，也不能停用
            tenant.setPackageId(null);
            tenant.setExpireTime(null);
            tenant.setAccountLimit(null);
            tenant.setStatus(EnableStatus.ENABLED);
        } else {
            checkPackage(tenant.getPackageId());
        }
        if (tenant.getStatus() == EnableStatus.ENABLED && old.getStatus() != EnableStatus.ENABLED) {
            databaseService.checkSettled(tenant.getId());
        }
        tenant.setAdminUserId(null);
        // 隔离方式不能修改：为空时 updateById 不更新该列
        tenant.setIsolation(null);
        updateById(tenant);
        if (old.getIsolation() == TenantIsolation.DATABASE) {
            publisher.publishEvent(new PlatformDataChangedEvent());
        } else if (!old.isPlatform() && !Objects.equals(old.getPackageId(), tenant.getPackageId())) {
            organization.syncMenus(tenant.getId(), lookup.packageMenuIds(tenant.getPackageId()));
            tokenService.evictAllLoginUsers();
        }
        if (tenant.getStatus() == EnableStatus.DISABLED && old.getStatus() != EnableStatus.DISABLED) {
            tokenService.kickTenant(tenant.getId());
        }
    }

    public void changeStatus(Long id, EnableStatus status) {
        requireEnabled();
        SysTenant tenant = getExisting(id);
        if (tenant.isPlatform() && status == EnableStatus.DISABLED) {
            throw new BizException("system.error.platformTenantCannotDisabled");
        }
        migrationService.checkNotRunning(id);
        if (status == EnableStatus.ENABLED) {
            databaseService.checkSettled(id);
        }
        update(Wrappers.<SysTenant>lambdaUpdate().set(SysTenant::getStatus, status)
                .set(SysTenant::getUpdateTime, LocalDateTime.now()).eq(SysTenant::getId, id));
        if (status == EnableStatus.DISABLED) {
            tokenService.kickTenant(id);
        }
    }

    /** 只删除租户记录（之后无法登录），业务数据保留，便于审计或恢复 */
    @Transactional
    public void delete(List<Long> ids) {
        requireEnabled();
        if (ids.contains(TenantContext.PLATFORM_TENANT_ID)) {
            throw new BizException("system.error.platformTenantCannotDeleted");
        }
        ids.forEach(migrationService::checkNotRunning);
        List<SysTenant> tenants = listByIds(ids);
        if (tenants.stream().anyMatch(t -> t.getStatus() != EnableStatus.DISABLED)) {
            throw new BizException("system.error.disableTenantBeforeDeleting");
        }
        removeByIds(ids);
        ids.forEach(tokenService::kickTenant);
    }

    /**
     * 套餐菜单变化后同步使用该套餐的租户：租户管理员的菜单与套餐一致，其他角色去掉套餐之外的菜单
     */
    void syncPackageTenants(Long packageId, Set<Long> menuIds) {
        list(Wrappers.<SysTenant>lambdaQuery().select(SysTenant::getId, SysTenant::getIsolation).eq(SysTenant::getPackageId, packageId))
                .stream().filter(t -> t.getIsolation() != TenantIsolation.DATABASE)
                .forEach(t -> organization.syncMenus(t.getId(), menuIds));
        // 独立数据库的租户不能与套餐在同一事务内修改，提交后同步
        publisher.publishEvent(new PlatformDataChangedEvent());
        tokenService.evictAllLoginUsers();
    }

    long countByPackage(Long packageId) {
        return count(Wrappers.<SysTenant>lambdaQuery().eq(SysTenant::getPackageId, packageId));
    }

    Map<Long, Long> countByPackages() {
        return list(Wrappers.<SysTenant>lambdaQuery().select(SysTenant::getPackageId).isNotNull(SysTenant::getPackageId))
                .stream().collect(Collectors.groupingBy(SysTenant::getPackageId, Collectors.counting()));
    }

    private void fill(List<SysTenant> tenants) {
        if (tenants.isEmpty()) {
            return;
        }
        Set<Long> packageIds = tenants.stream().map(SysTenant::getPackageId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> packageNames = packageIds.isEmpty() ? Map.of() : packageMapper.selectByIds(packageIds).stream()
                .collect(Collectors.toMap(SysTenantPackage::getId, SysTenantPackage::getName));
        List<Long> shared = tenants.stream().filter(t -> t.getIsolation() != TenantIsolation.DATABASE).map(SysTenant::getId).toList();
        Map<Long, Long> counts = shared.isEmpty() ? Map.of() : baseMapper.selectAccountCounts(shared).stream()
                .collect(Collectors.toMap(TenantAccountCount::tenantId, TenantAccountCount::accountCount));
        Map<Long, Long> dedicated = countDedicatedAccounts(tenants);
        tenants.forEach(t -> {
            t.setPackageName(t.getPackageId() == null ? null : packageNames.get(t.getPackageId()));
            t.setAccountCount(t.getIsolation() == TenantIsolation.DATABASE
                    ? dedicated.get(t.getId()) : counts.getOrDefault(t.getId(), 0L));
        });
    }

    /** 各租户库同时查询：有租户库不可用时，列表最多等待一次连接超时 */
    private Map<Long, Long> countDedicatedAccounts(List<SysTenant> tenants) {
        Map<Long, Long> counts = new ConcurrentHashMap<>();
        CompletableFuture.allOf(tenants.stream().filter(t -> t.getIsolation() == TenantIsolation.DATABASE)
                .map(t -> CompletableFuture.runAsync(() -> {
                    Long count = readTenant(t, () -> userMapper.selectCount(Wrappers.emptyWrapper()));
                    if (count != null) {
                        counts.put(t.getId(), count);
                    }
                }, applicationTaskExecutor)).toArray(CompletableFuture[]::new)).join();
        return counts;
    }

    /** 读取租户的数据用于展示；独立数据库无法连接时返回 null，不影响列表和修改连接信息 */
    private <T> T readTenant(SysTenant tenant, Supplier<T> query) {
        try {
            return TenantContext.callAs(tenant.getId(), query);
        } catch (RuntimeException e) {
            if (tenant.getIsolation() != TenantIsolation.DATABASE) {
                throw e;
            }
            log.warn("Failed to read the database of tenant {}", tenant.getId(), e);
            return null;
        }
    }

    private SysTenantPackage checkPackage(Long packageId) {
        if (packageId == null) {
            throw new BizException("system.error.selectPlan");
        }
        SysTenantPackage pkg = packageMapper.selectById(packageId);
        if (pkg == null) {
            throw new BizException("system.error.planDoesNotExist");
        }
        if (pkg.getStatus() != EnableStatus.ENABLED) {
            throw new BizException("system.error.planHasDisabled", pkg.getName());
        }
        return pkg;
    }

    private void checkNameUnique(SysTenant tenant) {
        tenant.setName(tenant.getName().trim());
        SysTenant exist = getOne(Wrappers.<SysTenant>lambdaQuery().eq(SysTenant::getName, tenant.getName()));
        if (exist != null && !Objects.equals(exist.getId(), tenant.getId())) {
            throw new BizException("system.error.tenantNameAlreadyExists");
        }
    }

    private SysTenant getExisting(Long id) {
        SysTenant tenant = getById(id);
        if (tenant == null) {
            throw new BizException("system.error.tenantDoesNotExist");
        }
        return tenant;
    }

    private void requireEnabled() {
        if (!lookup.isEnabled()) {
            throw new BizException("system.error.saasModeNotEnabledLemonTenant");
        }
    }
}
