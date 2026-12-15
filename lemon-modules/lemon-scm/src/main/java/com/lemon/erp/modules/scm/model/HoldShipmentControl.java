package com.lemon.erp.modules.scm.model;

import com.lemon.erp.framework.setting.OptionEnum;

/**
 * 「暂缓发货」事项对销售出库的控制方式（业务参数 scm.holdShipment.control），label 为消息键。
 * 客户或订单有未完成的暂缓发货事项时：提示（默认：出库页面提示，确认后仍可出库）/ 禁止出库 / 不控制
 */
public enum HoldShipmentControl implements OptionEnum {
    /** 出库页面提示，确认后仍可出库 */
    WARN("scm.label.holdShipmentWarn"),
    /** 禁止出库：事项完成或取消后才能出库 */
    BLOCK("scm.label.holdShipmentBlock"),
    /** 不控制 */
    NONE("scm.label.noControl");

    private final String label;

    HoldShipmentControl(String label) {
        this.label = label;
    }

    @Override
    public String label() {
        return label;
    }
}
