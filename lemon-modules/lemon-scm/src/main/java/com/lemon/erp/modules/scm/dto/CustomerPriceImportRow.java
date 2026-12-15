package com.lemon.erp.modules.scm.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 客户执行价导入的一行（与导出的列一致，导出的文件修改后可直接导入）
 *
 * @param customerCode 客户编码
 * @param materialCode 物料编码
 * @param price        执行价（含税、基本单位、本位币）
 * @param taxRate      税率（%），为空表示开单时不改税率
 * @param beginDate    开始日期，为空表示不限；同一客户、物料、开始日期的价格已存在时更新，否则新增（不能与其他价格段重叠）
 * @param endDate      结束日期，为空表示长期有效
 */
public record CustomerPriceImportRow(
        @NotBlank(message = "{scm.valid.customerPriceCustomerCode}") String customerCode,
        @NotBlank(message = "{scm.valid.customerPriceMaterialCode}") String materialCode,
        @NotNull(message = "{scm.valid.customerPricePrice}")
        @DecimalMin(value = "0", message = "{scm.valid.customerPricePrice}")
        @Digits(integer = 14, fraction = 4, message = "{scm.valid.customerPricePriceDigits}") BigDecimal price,
        @DecimalMin(value = "0", message = "{scm.valid.customerPriceTaxRate}")
        @DecimalMax(value = "100", message = "{scm.valid.customerPriceTaxRate}") BigDecimal taxRate,
        @Size(max = 255, message = "{scm.valid.customerPriceRemark}") String remark,
        LocalDate beginDate,
        LocalDate endDate) {

    /** 没有有效期（长期有效） */
    public CustomerPriceImportRow(String customerCode, String materialCode, BigDecimal price, BigDecimal taxRate, String remark) {
        this(customerCode, materialCode, price, taxRate, remark, null, null);
    }
}
