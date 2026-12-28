package com.lemon.erp.modules.mes.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_report")
public class MesReport extends BaseEntity {

    private Long woId;

    private Long opId;

    private LocalDate reportDate;

    private BigDecimal goodQty;

    private BigDecimal scrapQty;

    private BigDecimal hours;

    private String remark;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    /** 操作员（计件工资归属） */
    private Long operatorId;

    /** 计件工资 = 合格数 × 工序计件单价 */
    private BigDecimal pieceWage;

    /** 生产设备（设备 OEE） */
    private Long equipmentId;

    /** 使用的模具工装 */
    private Long moldId;

    /** 班次，工作中心不分班次时为空 */
    private Long shiftId;

    /** 对应的派工，没有派工时为空 */
    private Long dispatchId;

    /** 末道工序报工的合格数量由哪张成品检验单检验，撤销报工时据此作废相应的合格数量 */
    @JsonIgnore
    private Long fqcInspectionId;

    /** 工序委外收回生成的报工：收发记录，没有工时、操作员和计件工资 */
    private Long outsourceLogId;

    /** 工序委外的含税加工费（合格数 × 含税单价），应付单以本记录为来源 */
    @JsonIgnore
    private BigDecimal outsourceAmount;

    @JsonIgnore
    private BigDecimal outsourceTax;

    /** 计入工单成本的加工费：不含税金额，小规模纳税人为含税金额 */
    @JsonIgnore
    private BigDecimal outsourceCost;

    /** 模次，累计到模具的使用次数 */
    private Integer shots;

    @TableField(exist = false)
    private String woNo;

    @TableField(exist = false)
    private Integer opSeq;

    @TableField(exist = false)
    private String opName;

    @TableField(exist = false)
    private String workCenterName;

    @TableField(exist = false)
    private String shiftName;

    @TableField(exist = false)
    private String createByName;
    @TableField(exist = false)
    private String operatorName;
    @TableField(exist = false)
    private String equipmentName;
    @TableField(exist = false)
    private String moldCode;
}
