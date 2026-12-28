package com.lemon.erp.modules.crm.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * 服务工单转不合格品处理单（来源为客户投诉）
 *
 * @param woNo 生产工单号，返工处置时需要
 */
public record TicketNcrRequest(
        @NotNull(message = "{crm.valid.selectProduct}") Long materialId,
        @NotNull(message = "{crm.valid.enterDefectiveQty}") @DecimalMin(value = "0", inclusive = false, message = "{crm.valid.enterDefectiveQty}")
        @Digits(integer = 14, fraction = 4) BigDecimal qty,
        @Size(max = 64) String batchNo,
        @Size(max = 32) String woNo,
        @Size(max = 32) String defectType,
        @NotBlank(message = "{crm.valid.enterProblemDescription}") @Size(max = 500, message = "{crm.valid.problemDescriptionTooLong}") String description) {
}
