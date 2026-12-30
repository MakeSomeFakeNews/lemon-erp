package com.lemon.erp.modules.mes.model;

/** 派工状态，与字典 mes_dispatch_status 对应 */
public enum DispatchStatus {
    /** 待完成 */
    PENDING,
    /** 已完成：合格 + 报废达到派工数量 */
    DONE,
    /** 已取消：剩余数量不再做；工单已结束时未完成的派工也按此显示 */
    CLOSED
}
