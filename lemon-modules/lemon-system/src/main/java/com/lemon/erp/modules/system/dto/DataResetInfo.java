package com.lemon.erp.modules.system.dto;

/**
 * 账套初始化页面的信息
 *
 * @param tenantEnabled 是否 SaaS 模式
 * @param tenantName    当前租户名称
 * @param confirmText   需要输入的确认文字：SaaS 模式为租户名称，单租户模式为固定文字（按界面语言）
 * @param admin         当前用户是否管理员（角色编码 admin），只有管理员能执行
 * @param otherSessions 本租户其他在线会话数（执行时下线）
 */
public record DataResetInfo(boolean tenantEnabled, String tenantName, String confirmText, boolean admin, int otherSessions) {
}
