package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 检验单的不良明细：一张检验单可以记录多种不良。同一件产品可能有多种不良，各种不良的数量合计可以大于不良数量
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("qms_inspection_defect")
public class QmsInspectionDefect extends BaseEntity {

    private Long inspectionId;

    /** 不良类型(业务字典 mes_defect_type) */
    private String defectType;

    private BigDecimal qty;
}
