package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.DispatchStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 派工的请求
 */
public final class DispatchRequests {

    private DispatchRequests() {
    }

    public record Save(@NotEmpty(message = "{mes.valid.addDispatchLines}") @Size(max = 200) List<@Valid @NotNull Line> items) {
    }

    /** 人员、班组、设备至少填写一项 */
    public record Line(
            @NotNull(message = "{mes.valid.selectOperation}") Long woId,
            @NotNull(message = "{mes.valid.selectOperation}") Long opId,
            Long userId,
            Long deptId,
            Long equipmentId,
            @NotNull(message = "{mes.valid.enterQuantity}") @DecimalMin(value = "0", inclusive = false, message = "{mes.valid.quantityMustGreater}")
            @Digits(integer = 14, fraction = 4, message = "{mes.valid.quantityAllowsMostDecimalPlaces}") BigDecimal qty,
            LocalDate planDate,
            Long shiftId,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark) {
    }

    public record Query(DispatchStatus status, Long userId, Long deptId, Long workCenterId, Long shiftId, String keyword, LocalDate planBegin, LocalDate planEnd) {
    }

    /** 从派给自己的任务报工，操作员为本人 */
    public record Report(
            @NotNull(message = "{mes.valid.selectReportDate}") LocalDate reportDate,
            @NotNull(message = "{mes.valid.enterGoodQuantity}") @DecimalMin(value = "0", message = "{mes.valid.goodQuantityCannotLess}")
            @Digits(integer = 14, fraction = 4) BigDecimal goodQty,
            @DecimalMin(value = "0", message = "{mes.valid.scrapQuantityCannotLess}") @Digits(integer = 14, fraction = 4) BigDecimal scrapQty,
            @NotNull(message = "{mes.valid.enterHours}") @DecimalMin(value = "0", message = "{mes.valid.hoursCannotLess}")
            @Digits(integer = 14, fraction = 4) BigDecimal hours,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark,
            Long equipmentId,
            Long moldId,
            Long shiftId) {
    }
}
