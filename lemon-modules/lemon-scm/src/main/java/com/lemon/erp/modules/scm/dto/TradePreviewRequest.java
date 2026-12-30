package com.lemon.erp.modules.scm.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/** 引用订单时预览各行金额。未录入数量的行仅回显单价 */
public record TradePreviewRequest(
        @NotNull(message = "{scm.valid.selectOrder}") Long orderId,
        Boolean replenish,
        @DecimalMin(value = "0", message = "{scm.valid.orderDiscountCannotNegative}")
        @Digits(integer = 16, fraction = 2, message = "{scm.valid.wholeDiscountDecimals}") BigDecimal orderDiscount,
        @NotEmpty(message = "{scm.valid.addLineItems}") @Size(max = 500, message = "{scm.valid.lineItemsCannotExceed}")
        List<@Valid @NotNull Line> items) {

    public record Line(
            @NotNull(message = "{scm.valid.selectOrderLine}") Long orderItemId,
            @DecimalMin(value = "0", message = "{scm.valid.quantityMustGreater}")
            @Digits(integer = 14, fraction = 4, message = "{scm.valid.quantityAllowsMostDecimalPlaces}") BigDecimal qty) {
    }
}
