package com.lemon.erp.modules.system.dto;

import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.company.CompanyProfile;
import com.lemon.erp.framework.company.TaxpayerType;

/**
 * 企业信息页面：保存的企业信息，以及企业名称未填写时打印等使用的名称（租户名称，未开启 SaaS 模式时为空）
 */
public record CompanyView(String name, String taxNo, String legalPerson, String address, String phone, String bankName, String bankAccount,
                          TaxpayerType taxpayerType, AccountingStandard accountingStandard, String fallbackName) {

    public static CompanyView of(CompanyProfile p, String fallbackName) {
        return new CompanyView(p.name(), p.taxNo(), p.legalPerson(), p.address(), p.phone(), p.bankName(), p.bankAccount(),
                p.taxpayerType(), p.accountingStandard(), fallbackName);
    }

    /**
     * 能否切换会计制度
     *
     * @param reason 不能切换的原因（已翻译），可以时为空
     */
    public record StandardCheck(boolean allowed, String reason) {
    }
}
