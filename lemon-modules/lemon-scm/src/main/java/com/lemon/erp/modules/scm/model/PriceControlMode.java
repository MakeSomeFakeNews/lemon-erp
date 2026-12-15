package com.lemon.erp.modules.scm.model;

/**
 * 价格控制方式（字典 scm_price_control_mode）
 */
public enum PriceControlMode {
    /** 提示：订单页面提示，仍可保存 */
    WARN,
    /** 禁止保存 */
    BLOCK,
    /**
     * 需审批（只用于最低销售价，最高采购价按「提示」处理）：可以保存，审核时发布了销售订单审批流程则提交审批（流程变量 belowMinPrice = 1），
     * 未发布时只能由有「允许低于最低售价」权限的人员审核；直接开单的销售出库只能由有该权限的人员审核记账
     */
    APPROVE
}
