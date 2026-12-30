package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.demo.DemoProperties;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.TokenService;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantResetGuard;
import com.lemon.erp.modules.system.dto.DataResetInfo;
import com.lemon.erp.modules.system.dto.DataResetRequest;
import com.lemon.erp.modules.system.dto.DataResetResult;
import com.lemon.erp.modules.system.entity.SysUser;
import com.lemon.erp.modules.system.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 账套初始化：清空当前租户的业务数据（可连同基础资料），恢复到开通时的状态重新使用。
 * <p>
 * 只有管理员（角色编码 admin：平台的超级管理员、其他租户的租户管理员）能执行，需输入确认文字（SaaS 模式为租户名称）
 * 和本人密码；演示模式下禁止。执行前让本租户的其他会话下线，执行期间本租户不能登录（{@link TenantResetGuard}）。
 * 各模块的 {@link TenantDataCleaner} 只删除本模块的表、只删当前租户的行（SQL 带 tenant_id 条件，SaaS 模式下租户插件再加一次），
 * 平台共享的表、其他租户不受影响。不包在一个事务中：每批删除单独提交，失败后重新执行即可继续。
 * 结果（各表删除的行数）记入操作日志，操作日志和登录日志本身保留
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysDataResetService {

    /** 单租户模式的确认文字（消息键） */
    private static final String CONFIRM_WORD = "system.text.dataResetConfirmWord";

    private final ObjectProvider<TenantDataCleaner> cleaners;
    private final TenantResetGuard guard;
    private final TokenService tokenService;
    private final SysTenantLookup tenantLookup;
    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final DemoProperties demoProperties;

    public DataResetInfo info() {
        LoginUser user = SecurityUtils.getLoginUser();
        Long tenantId = TenantContext.require();
        int others = (int) tokenService.listSessions().stream()
                .filter(s -> tenantId.equals(s.tenantId()) && !s.tokenId().equals(user.tokenId()))
                .count();
        return new DataResetInfo(tenantLookup.isEnabled(), tenantLookup.currentTenantName(), confirmText(),
                isAdmin(user), others);
    }

    public DataResetResult reset(DataResetRequest req) {
        if (demoProperties.isEnabled()) {
            throw new BizException("framework.error.demoModeReadOnly");
        }
        LoginUser user = SecurityUtils.getLoginUser();
        if (!isAdmin(user)) {
            throw new BizException("system.error.dataResetAdminOnly");
        }
        String text = req.confirmText().trim();
        if (!text.equals(confirmText()) && (tenantLookup.isEnabled()
                || !text.equals(Messages.get(Messages.DEFAULT_LOCALE, CONFIRM_WORD)))) {
            throw new BizException("system.error.dataResetConfirmMismatch");
        }
        SysUser self = userMapper.selectById(user.userId());
        if (self == null || !passwordEncoder.matches(req.password(), self.getPassword())) {
            throw new BizException("system.error.dataResetPasswordIncorrect");
        }
        Long tenantId = TenantContext.require();
        long start = System.currentTimeMillis();
        guard.begin(tenantId);
        try {
            int kicked = tokenService.kickTenant(tenantId, user.tokenId());
            List<TenantDataCleaner> ordered = cleaners.orderedStream().toList();
            Set<String> masterTypes = ordered.stream().flatMap(c -> c.masterRecordTypes().stream()).collect(Collectors.toSet());
            TenantResetContext context = new TenantResetContext(req.scope(), tenantId, masterTypes, () -> guard.checkOwnership(tenantId));
            log.warn("Tenant {} data reset ({}) started by user {}", tenantId, req.scope(), user.username());
            for (TenantDataCleaner cleaner : ordered) {
                guard.checkOwnership(tenantId);
                cleaner.clean(context);
            }
            guard.checkOwnership(tenantId);
            // 部门、门户账号可能变化：清除本租户全部用户的权限缓存（重新加载部门、角色）
            userMapper.selectList(Wrappers.<SysUser>lambdaQuery().select(SysUser::getId))
                    .forEach(u -> tokenService.evictLoginUser(u.getId()));
            List<DataResetResult.Table> tables = context.deleted().entrySet().stream()
                    .map(e -> new DataResetResult.Table(e.getKey(), e.getValue()))
                    .sorted(Comparator.comparingLong(DataResetResult.Table::rows).reversed()
                            .thenComparing(DataResetResult.Table::name))
                    .toList();
            long total = tables.stream().mapToLong(DataResetResult.Table::rows).sum();
            long duration = System.currentTimeMillis() - start;
            log.warn("Tenant {} data reset ({}) finished: {} rows in {} ms", tenantId, req.scope(), total, duration);
            return new DataResetResult(req.scope(), total, tables, kicked, duration);
        } finally {
            guard.end(tenantId);
        }
    }

    private String confirmText() {
        return tenantLookup.isEnabled() ? Objects.requireNonNullElse(tenantLookup.currentTenantName(), "")
                : Messages.get(CONFIRM_WORD);
    }

    private static boolean isAdmin(LoginUser user) {
        return user.roles().contains(PermissionService.ADMIN_ROLE) && user.portalKind() == null;
    }
}
