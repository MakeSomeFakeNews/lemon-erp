package com.lemon.erp.modules.scm.model;

/**
 * 待处理事项列表的「我的」筛选：我负责的、我登记的（只按负责人 / 登记人过滤，不受单据数据权限限制）
 */
public enum DocIssueMine {
    /** 我负责的 */
    ASSIGNED,
    /** 我登记的 */
    CREATED
}
