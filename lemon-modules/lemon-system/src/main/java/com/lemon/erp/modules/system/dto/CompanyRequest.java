package com.lemon.erp.modules.system.dto;

import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.company.TaxpayerType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 保存企业信息：纳税人识别号为 15 ~ 20 位数字或大写字母（统一社会信用代码 18 位），保存时去掉空格并转为大写
 */
public record CompanyRequest(
        @Size(max = 128, message = "{system.valid.companyNameTooLong}") String name,
        @Pattern(regexp = "^\\s*([0-9A-Za-z]{15,20})?\\s*$", message = "{system.valid.companyTaxNoInvalid}") String taxNo,
        @Size(max = 64, message = "{system.valid.companyLegalPersonTooLong}") String legalPerson,
        @Size(max = 255, message = "{system.valid.companyAddressTooLong}") String address,
        @Size(max = 64, message = "{system.valid.companyPhoneTooLong}") String phone,
        @Size(max = 128, message = "{system.valid.companyBankNameTooLong}") String bankName,
        @Size(max = 64, message = "{system.valid.companyBankAccountTooLong}") String bankAccount,
        @NotNull(message = "{system.valid.companyTaxpayerTypeRequired}") TaxpayerType taxpayerType,
        @NotNull(message = "{system.valid.companyStandardRequired}") AccountingStandard accountingStandard) {
}
