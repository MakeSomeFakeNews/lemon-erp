package com.lemon.erp.modules.hr.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 工资月份互斥行。工资表尚未生成或已删除时仍然存在，每个租户、月份一行 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("hr_payroll_month")
public class HrPayrollMonth extends BaseEntity {

    private Integer period;

    /** 生成工资草稿后考勤、假勤发生变化，确认前须重新生成 */
    private Integer attendanceChanged;
}
