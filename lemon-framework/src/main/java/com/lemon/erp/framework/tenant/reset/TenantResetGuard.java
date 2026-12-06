package com.lemon.erp.framework.tenant.reset;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.cache.CacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 账套初始化进行中的标记：同一租户不能同时执行两次，执行期间本租户不能登录（{@code TokenService.createToken} 检查）。
 * 本实例内用集合保证互斥，缓存中的标记（{@link #KEY}，最长 {@link #TTL}，结束时删除）供登录和其他实例判断
 */
@Component
@RequiredArgsConstructor
public class TenantResetGuard {

    public static final String KEY = "tenant:reset:";
    static final Duration TTL = Duration.ofHours(1);

    private final CacheService cache;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();

    /** 开始：本租户已有初始化在进行时报错 */
    public void begin(Long tenantId) {
        if (!running.add(tenantId)) {
            throw new BizException("framework.error.tenantResetting");
        }
        if (cache.get(KEY + tenantId, Long.class) != null) {
            running.remove(tenantId);
            throw new BizException("framework.error.tenantResetting");
        }
        cache.set(KEY + tenantId, System.currentTimeMillis(), TTL);
    }

    public void end(Long tenantId) {
        cache.delete(KEY + tenantId);
        running.remove(tenantId);
    }

    /** 本租户正在初始化时报错（登录时检查） */
    public void checkNotResetting(Long tenantId) {
        if (tenantId != null && cache.get(KEY + tenantId, Long.class) != null) {
            throw new BizException("framework.error.tenantResetting");
        }
    }
}
