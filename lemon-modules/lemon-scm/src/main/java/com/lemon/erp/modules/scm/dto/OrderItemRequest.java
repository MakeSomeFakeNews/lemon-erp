package com.lemon.erp.modules.scm.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 订单明细
 *
 * @param price        含税单价（有行折扣时为折前单价）
 * @param discountRate 行折扣率（%，0 ~ 100，如 10 表示优惠 10%），可为空；与折扣额都填时按折扣率（见 LineDiscounts）
 * @param discountAmount 行折扣额（含税，本行合计），可为空
 * @param taxRate      税率（%），为空时取订单发票类型的税率，没有时取业务参数「默认税率」
 * @param deliveryDate 交货日期，不填取订单的交货日期
 */
public record OrderItemRequest(
        @NotNull(message = "{scm.valid.selectMaterial}") Long materialId,
        @NotNull(message = "{scm.valid.enterQuantity}")
        @DecimalMin(value = "0", inclusive = false, message = "{scm.valid.quantityMustGreater}")
        @Digits(integer = 14, fraction = 4, message = "{scm.valid.quantityAllowsMostDecimalPlaces}") BigDecimal qty,
        @NotNull(message = "{scm.valid.enterUnitPrice}")
        @DecimalMin(value = "0", message = "{scm.valid.unitPriceCannotLess}")
        @Digits(integer = 14, fraction = 4, message = "{scm.valid.unitPriceAllowsMostDecimalPlaces}") BigDecimal price,
        @DecimalMin(value = "0", message = "{scm.valid.taxRateCannotNegative}") @DecimalMax(value = "100", message = "{scm.valid.taxRateCannotExceed}") BigDecimal taxRate,
        LocalDate deliveryDate,
        @Size(max = 255, message = "{scm.valid.remarkCannotExceedCharacters}") String remark,
        @Size(max = 16, message = "{scm.valid.unitCannotExceedCharacters}") String unitName,
        @DecimalMin(value = "0", message = "{scm.valid.discountRateRange}") @DecimalMax(value = "100", message = "{scm.valid.discountRateRange}")
        @Digits(integer = 3, fraction = 2, message = "{scm.valid.discountRateRange}") BigDecimal discountRate,
        @DecimalMin(value = "0", message = "{scm.valid.discountAmountNegative}")
        @Digits(integer = 16, fraction = 2, message = "{scm.valid.discountAmountDecimals}") BigDecimal discountAmount,
        Long previousItemId) {

    public OrderItemRequest(Long materialId, BigDecimal qty, BigDecimal price, BigDecimal taxRate,
                            LocalDate deliveryDate, String remark, String unitName, BigDecimal discountRate, BigDecimal discountAmount) {
        this(materialId, qty, price, taxRate, deliveryDate, remark, unitName, discountRate, discountAmount, null);
    }

    /** 没有行折扣 */
    public OrderItemRequest(Long materialId, BigDecimal qty, BigDecimal price, BigDecimal taxRate, LocalDate deliveryDate, String remark,
                            String unitName) {
        this(materialId, qty, price, taxRate, deliveryDate, remark, unitName, null, null);
    }

    /**
     * 数量、单价按基本单位；unitName 为录入时使用的辅助单位（仅用于显示，换算率取物料的辅助单位设置）
     */
    public OrderItemRequest(Long materialId, BigDecimal qty, BigDecimal price, BigDecimal taxRate, LocalDate deliveryDate, String remark) {
        this(materialId, qty, price, taxRate, deliveryDate, remark, null);
    }
}
