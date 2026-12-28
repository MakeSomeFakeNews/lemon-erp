package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.DispatchStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 派工：把工单一道工序的一部分数量派给人员、班组（部门）或设备。报工后累计完成数量
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_dispatch")
public class MesDispatch extends BaseEntity {

    private Long woId;

    private Long opId;

    /** 派给的人员；填写了人员时只有本人能看到，没有填写时班组成员都能看到 */
    private Long userId;

    /** 派给的班组（部门） */
    private Long deptId;

    private Long equipmentId;

    private BigDecimal qty;

    private BigDecimal goodQty;

    private BigDecimal scrapQty;

    private BigDecimal hours;

    private LocalDate planDate;

    /** 班次，不指定为空 */
    private Long shiftId;

    private DispatchStatus status;

    private String remark;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String woNo;
    @TableField(exist = false)
    private BigDecimal woQty;
    @TableField(exist = false)
    private String materialCode;
    @TableField(exist = false)
    private String materialName;
    @TableField(exist = false)
    private String spec;
    @TableField(exist = false)
    private String unit;
    @TableField(exist = false)
    private Integer opSeq;
    @TableField(exist = false)
    private String opName;
    @TableField(exist = false)
    private BigDecimal stdHours;
    @TableField(exist = false)
    private BigDecimal pieceRate;
    @TableField(exist = false)
    private Long workCenterId;
    @TableField(exist = false)
    private String workCenterName;
    /** 工作中心的班次 ID，逗号分隔 */
    @TableField(exist = false)
    private String shiftIds;
    @TableField(exist = false)
    private String shiftName;
    @TableField(exist = false)
    private String userName;
    @TableField(exist = false)
    private String deptName;
    @TableField(exist = false)
    private String equipmentName;
    @TableField(exist = false)
    private String createByName;
    @TableField(exist = false)
    private Boolean overdue;

    /** 我的任务详情：工序现在还可报工的数量（上道工序的合格数限制） */
    @TableField(exist = false)
    private BigDecimal reportableQty;
    @TableField(exist = false)
    private Boolean firstArticlePending;
    /** 我的任务详情：领用到工单的模具 */
    @TableField(exist = false)
    private List<MesMold> molds;

    /** 未完成的数量 */
    public BigDecimal getRemainingQty() {
        return qty == null || goodQty == null || scrapQty == null ? null : qty.subtract(goodQty).subtract(scrapQty).max(BigDecimal.ZERO);
    }
}
