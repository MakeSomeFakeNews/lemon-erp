package com.lemon.erp.framework.company;

/**
 * 企业基本信息（每个租户一份），供打印抬头、发票开票方、对账单、税务处理等统一读取
 *
 * @param name               企业名称（营业执照上的全称），未填写时为空，显示时用 {@link CompanyProfileProvider#companyName()}
 * @param taxNo              纳税人识别号 / 统一社会信用代码
 * @param legalPerson        法定代表人
 * @param address            注册地址
 * @param phone              电话
 * @param bankName           开户行
 * @param bankAccount        银行账号
 * @param taxpayerType       纳税人类型
 * @param accountingStandard 适用会计制度
 */
public record CompanyProfile(String name, String taxNo, String legalPerson, String address, String phone, String bankName,
                             String bankAccount, TaxpayerType taxpayerType, AccountingStandard accountingStandard) {

    /** 没有保存过企业信息时的默认值：一般纳税人、企业会计准则 */
    public static CompanyProfile defaults() {
        return new CompanyProfile(null, null, null, null, null, null, null, TaxpayerType.GENERAL, AccountingStandard.ENTERPRISE);
    }

    /** 是否小规模纳税人 */
    public boolean smallScale() {
        return taxpayerType == TaxpayerType.SMALL;
    }
}
