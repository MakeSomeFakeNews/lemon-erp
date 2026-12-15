package com.lemon.erp.modules.scm.model;

import com.lemon.erp.framework.setting.OptionEnum;

/**
 * 低于成本价销售的控制方式（业务参数 scm.sales.belowCost），label 为消息键。
 * 按成交价（扣行折扣、促销、整单优惠后，不含税、本位币、基本单位）与物料当前的移动加权平均成本比较，赠品不比较；
 * 有「允许低于成本价」权限（scm:sales:belowCost）的人员不受控制
 */
public enum BelowCostControl implements OptionEnum {
    /** 不控制 */
    NONE("scm.label.noControl"),
    /** 保存时提示，记录操作日志 */
    WARN("scm.label.belowCostWarn"),
    /** 禁止保存 */
    BLOCK("scm.label.belowCostBlock"),
    /** 需审批：销售订单提交审批（流程变量 belowCost = 1），未发布流程时只能由有权限的人员审核；直接开单只能由有权限的人员审核记账 */
    APPROVE("scm.label.belowCostApprove");

    private final String label;

    BelowCostControl(String label) {
        this.label = label;
    }

    @Override
    public String label() {
        return label;
    }
}
