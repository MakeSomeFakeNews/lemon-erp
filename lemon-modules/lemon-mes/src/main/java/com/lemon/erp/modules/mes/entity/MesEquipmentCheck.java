package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.CheckResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.util.List;

/** 设备点检记录，同一设备一天可以点检多次 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_equipment_check")
public class MesEquipmentCheck extends BaseEntity {

    private Long equipmentId;

    private LocalDate checkDate;

    private CheckResult result;

    private String remark;

    /** 异常报修的维修单 */
    private Long maintenanceId;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String equipmentCode;
    @TableField(exist = false)
    private String equipmentName;
    @TableField(exist = false)
    private String workCenterName;
    @TableField(exist = false)
    private String maintenanceNo;
    @TableField(exist = false)
    private String createByName;
    @TableField(exist = false)
    private List<MesEquipmentCheckItem> items;
}
