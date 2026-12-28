package com.lemon.erp.modules.mes.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;

/** 班次设置，整体保存：没有 ID 的新增，不在列表中的删除 */
public record ShiftRequest(@NotNull @Size(max = 10, message = "{mes.valid.mostShifts}") List<@Valid @NotNull Item> items) {

    public record Item(
            Long id,
            @NotBlank(message = "{mes.valid.enterShiftName}") @Size(max = 32, message = "{mes.valid.shiftNameTooLong}") String name,
            @NotNull(message = "{mes.valid.selectShiftTime}") @JsonFormat(pattern = "HH:mm") LocalTime startTime,
            @NotNull(message = "{mes.valid.selectShiftTime}") @JsonFormat(pattern = "HH:mm") LocalTime endTime,
            @NotNull(message = "{mes.valid.enterShiftHours}") @DecimalMin(value = "0", inclusive = false, message = "{mes.valid.enterShiftHours}")
            @Digits(integer = 2, fraction = 2) BigDecimal hours) {
    }
}
