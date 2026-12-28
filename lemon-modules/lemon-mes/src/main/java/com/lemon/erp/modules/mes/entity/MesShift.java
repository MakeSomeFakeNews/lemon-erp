package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalTime;

/** 生产班次，在工作中心上勾选；与人事考勤的班次（hr_shift）无关 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_shift")
public class MesShift extends BaseEntity {

    private String name;

    @JsonFormat(pattern = "HH:mm")
    private LocalTime startTime;

    /** 不晚于开始时间时为跨零点的班次 */
    @JsonFormat(pattern = "HH:mm")
    private LocalTime endTime;

    /** 每个资源的可用工时（扣除休息） */
    private BigDecimal hours;

    private Integer sort;
}
