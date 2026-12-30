package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 末道工序的报工与成品检验单的数量对应（多对多）：一次报工可以分几张检验单检验，一张检验单可以检验几次报工。
 * 每件产品只对应当前有效的一张检验单
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_report_inspection")
public class MesReportInspection extends BaseEntity {

    private Long woId;

    /** 末道工序的报工；为空表示重复送检，没有对应的产品，不能放行 */
    private Long reportId;

    private Long inspectionId;

    /** 重新检验的（返工、复检）：原来的检验单，这部分数量不再由它放行 */
    private Long sourceInspectionId;

    private BigDecimal qty;
}
