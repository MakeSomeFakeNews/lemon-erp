package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.CheckMethod;
import com.lemon.erp.modules.mes.model.CheckResult;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 点检记录的逐项结果（项目内容为点检时的快照） */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_equipment_check_item")
public class MesEquipmentCheckItem extends BaseEntity {

    private Long checkId;

    private Integer seq;

    private String name;

    private CheckMethod method;

    private String standard;

    private BigDecimal lowerLimit;

    private BigDecimal upperLimit;

    private String unit;

    /** 数值项目填写的数值 */
    private BigDecimal checkValue;

    private CheckResult result;

    /** 异常说明 */
    private String remark;
}
