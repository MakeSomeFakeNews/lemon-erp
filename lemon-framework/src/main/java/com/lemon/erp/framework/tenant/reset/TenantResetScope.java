package com.lemon.erp.framework.tenant.reset;

/**
 * 账套初始化的清理范围
 */
public enum TenantResetScope {
    /** 只清业务数据：单据、库存、凭证、往来、期初、审批记录、消息等，保留基础资料 */
    BUSINESS,
    /** 业务数据 + 基础资料（物料、客户供应商、仓库、部门、职位、员工等） */
    ALL
}
