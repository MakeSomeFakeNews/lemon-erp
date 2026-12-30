package com.lemon.erp.modules.crm.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * 服务工单发起纠正预防（8D，来源为客户投诉）
 */
public record TicketCapaRequest(
        @NotBlank(message = "{crm.valid.enterProblemDescription}") @Size(max = 128) String title,
        @Size(max = 1000) String description,
        @NotNull(message = "{crm.valid.selectCapaOwner}") Long ownerId,
        @NotNull(message = "{crm.valid.selectCapaDueDate}") LocalDate dueDate) {
}
