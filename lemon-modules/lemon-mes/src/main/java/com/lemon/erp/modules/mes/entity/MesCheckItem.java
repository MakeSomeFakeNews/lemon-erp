package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.CheckMethod;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 设备的点检项目 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_check_item")
public class MesCheckItem extends BaseEntity {

    private Long equipmentId;

    private Integer seq;

    private String name;

    private CheckMethod method;

    /** 判断标准，如「油位在上下刻度之间」 */
    private String standard;

    private BigDecimal lowerLimit;

    private BigDecimal upperLimit;

    private String unit;
}
