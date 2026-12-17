package com.lemon.erp.modules.mes.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** 产品编码 + 版本定位 BOM，子件编码定位明细。只有明确标记 remove 才删除子件。 */
public record BomImportRow(@NotBlank @Size(max = 64) String productCode,
                           @NotBlank @Size(max = 16) String version,
                           @NotBlank @Size(max = 64) String componentCode,
                           @DecimalMin(value = "0", inclusive = false) @Digits(integer = 12, fraction = 6) BigDecimal qty,
                           @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal lossRate,
                           @Size(max = 1000) String refDes, @Size(max = 255) String remark, Boolean remove) {
}
