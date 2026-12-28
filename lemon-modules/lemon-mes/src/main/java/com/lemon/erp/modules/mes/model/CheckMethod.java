package com.lemon.erp.modules.mes.model;

/** 点检项目的检查方式 */
public enum CheckMethod {
    /** 判断正常 / 异常 */
    JUDGE,
    /** 填写数值，超出上下限为异常 */
    NUMBER
}
