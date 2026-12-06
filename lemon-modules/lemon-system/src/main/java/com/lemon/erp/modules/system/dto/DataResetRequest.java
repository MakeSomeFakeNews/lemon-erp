package com.lemon.erp.modules.system.dto;

import com.lemon.erp.framework.tenant.reset.TenantResetScope;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * 账套初始化
 *
 * @param scope       清理范围
 * @param confirmText 确认文字：SaaS 模式为租户名称，单租户模式为固定文字（{@link DataResetInfo#confirmText()}）
 * @param password    当前用户的登录密码（操作日志中隐藏）
 */
public record DataResetRequest(
        @NotNull(message = "{system.valid.dataResetScopeRequired}") TenantResetScope scope,
        @NotBlank(message = "{system.valid.dataResetConfirmRequired}") String confirmText,
        @NotBlank(message = "{system.valid.dataResetPasswordRequired}") String password) {
}
