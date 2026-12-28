package com.lemon.erp.modules.mes.model;

/**
 * 检验单状态
 */
public enum InspectionStatus {
    /** 待检：业务发生时自动生成的检验任务，还没有录入结果 */
    PENDING,
    /** 草稿 */
    DRAFT,
    /** 已确认，不能修改删除 */
    CONFIRMED
}
