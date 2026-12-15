package com.lemon.erp.modules.hr.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * 修改待生效人事异动的生效日期：改为今天或之前时立即生效
 */
public record RescheduleRequest(@NotNull(message = "{hr.valid.selectEffectiveDate}") LocalDate changeDate) {
}
