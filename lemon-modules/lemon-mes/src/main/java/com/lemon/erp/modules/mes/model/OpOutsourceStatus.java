package com.lemon.erp.modules.mes.model;

/**
 * 工序委外单状态，与字典 mes_op_outsource_status 对应
 */
public enum OpOutsourceStatus {
    /** 草稿 */
    DRAFT,
    /** 审批中 */
    APPROVING,
    /** 执行中：可以发出、收回 */
    EXECUTING,
    /** 已完成：全部收回 */
    DONE,
    /** 已关闭：剩余数量不再委外 */
    CLOSED
}
