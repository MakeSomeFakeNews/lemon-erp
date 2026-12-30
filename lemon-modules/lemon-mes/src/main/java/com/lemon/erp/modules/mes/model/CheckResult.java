package com.lemon.erp.modules.mes.model;

/** 点检结果，与字典 mes_check_result 对应 */
public enum CheckResult {
    /** 正常 */
    NORMAL,
    /** 异常：至少一个项目异常 */
    ABNORMAL
}
