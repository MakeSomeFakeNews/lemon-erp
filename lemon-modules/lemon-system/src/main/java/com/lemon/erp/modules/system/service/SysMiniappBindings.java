package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.system.entity.SysMiniappUser;
import com.lemon.erp.modules.system.mapper.SysMiniappUserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * 微信与各租户用户的绑定。小程序登录时只有 openid、还不知道租户，因此所有租户（包括使用独立数据库的）都存在平台库，
 * 租户条件在这里指定
 */
@Component
@RequiredArgsConstructor
public class SysMiniappBindings {

    private final SysMiniappUserMapper mapper;
    private final TransactionTemplate transactionTemplate;

    /** 微信在各租户中的绑定 */
    public List<SysMiniappUser> findByOpenid(String openid) {
        return inPlatform(tenantId -> mapper.selectList(Wrappers.<SysMiniappUser>lambdaQuery()
                .eq(SysMiniappUser::getOpenid, openid).orderByAsc(SysMiniappUser::getTenantId)));
    }

    /** 当前租户中这些用户的绑定 */
    public List<SysMiniappUser> findByUsers(Collection<Long> userIds) {
        return inPlatform(tenantId -> mapper.selectList(Wrappers.<SysMiniappUser>lambdaQuery()
                .eq(SysMiniappUser::getTenantId, tenantId).in(SysMiniappUser::getUserId, userIds)));
    }

    /** 绑定当前租户的用户：替换该微信在本租户的绑定、该用户之前绑定的微信 */
    public void bind(Long userId, String openid) {
        inPlatform(tenantId -> transactionTemplate.execute(status -> {
            mapper.delete(Wrappers.<SysMiniappUser>lambdaQuery().eq(SysMiniappUser::getTenantId, tenantId)
                    .and(w -> w.eq(SysMiniappUser::getOpenid, openid).or().eq(SysMiniappUser::getUserId, userId)));
            SysMiniappUser binding = new SysMiniappUser();
            binding.setTenantId(tenantId);
            binding.setUserId(userId);
            binding.setOpenid(openid);
            return mapper.insert(binding);
        }));
    }

    /** 解除当前租户中这些用户的绑定，返回解除的数量 */
    public int unbind(Collection<Long> userIds) {
        return inPlatform(tenantId -> mapper.delete(Wrappers.<SysMiniappUser>lambdaQuery()
                .eq(SysMiniappUser::getTenantId, tenantId).in(SysMiniappUser::getUserId, userIds)));
    }

    private static <T> T inPlatform(Function<Long, T> action) {
        Long tenantId = TenantContext.currentOrPlatform();
        return TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> action.apply(tenantId));
    }
}
