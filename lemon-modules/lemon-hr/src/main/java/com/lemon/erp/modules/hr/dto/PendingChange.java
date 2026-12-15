package com.lemon.erp.modules.hr.dto;

import com.lemon.erp.modules.hr.model.ChangeType;

import java.time.LocalDate;

/**
 * 待生效的人事异动（生效日期在今天之后的转正、调岗、离职），员工列表和详情显示「待转正（某日生效）」
 *
 * @param id         异动 ID，修改生效日期、撤销时使用
 * @param changeDate 生效日期
 */
public record PendingChange(Long id, ChangeType type, LocalDate changeDate) {
}
