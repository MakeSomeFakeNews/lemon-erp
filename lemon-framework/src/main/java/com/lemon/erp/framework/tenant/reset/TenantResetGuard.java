package com.lemon.erp.framework.tenant.reset;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.cache.CacheService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** 初始化租约由共享缓存原子分配。进程退出后自动过期，旧持有者不能续期或清除新租约 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantResetGuard {

    public static final String KEY = "tenant:reset:";
    static final Duration TTL = Duration.ofHours(1);

    private final CacheService cache;
    private final Map<Long, String> running = new ConcurrentHashMap<>();

    public void begin(Long tenantId) {
        String owner = UUID.randomUUID().toString();
        if (running.putIfAbsent(tenantId, owner) != null) {
            throw new BizException("framework.error.tenantResetting");
        }
        boolean acquired = false;
        try {
            acquired = cache.acquireLease(KEY + tenantId, owner, TTL);
            if (!acquired) {
                throw new BizException("framework.error.tenantResetting");
            }
        } finally {
            if (!acquired) {
                running.remove(tenantId, owner);
            }
        }
    }

    /** 长时间执行的单个步骤由后台续期。每次删除前另行校验，缓存不可用或租约丢失时中止后续清理 */
    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    public void renew() {
        running.forEach((tenantId, owner) -> {
            try {
                if (!cache.renewLease(KEY + tenantId, owner, TTL)) {
                    log.warn("Reset lease lost for tenant {}", tenantId);
                }
            } catch (RuntimeException e) {
                log.error("Cannot renew reset lease for tenant {}", tenantId, e);
            }
        });
    }

    public void checkOwnership(Long tenantId) {
        String owner = running.get(tenantId);
        if (owner == null || !owner.equals(cache.get(KEY + tenantId, String.class))) {
            throw new BizException("framework.error.tenantResetLeaseLost");
        }
    }

    public void end(Long tenantId) {
        String owner = running.remove(tenantId);
        if (owner != null) {
            cache.releaseLease(KEY + tenantId, owner);
        }
    }

    /** 本租户正在初始化时报错（登录时检查），兼容历史数值型标记 */
    public void checkNotResetting(Long tenantId) {
        if (tenantId != null && (running.containsKey(tenantId) || cache.get(KEY + tenantId, Object.class) != null)) {
            throw new BizException("framework.error.tenantResetting");
        }
    }
}
