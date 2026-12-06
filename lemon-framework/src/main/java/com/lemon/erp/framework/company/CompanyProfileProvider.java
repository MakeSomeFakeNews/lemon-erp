package com.lemon.erp.framework.company;

/**
 * 读取当前租户的企业基本信息，由系统模块实现（{@code SysCompanyService}，按租户缓存）。
 * 采购、销售、财务、发票、打印等模块统一经过这里取企业名称、税号、纳税人类型和会计制度，不直接访问系统模块的表
 */
public interface CompanyProfileProvider {

    /** 当前租户的企业信息，没有保存过时为默认值（一般纳税人、企业会计准则） */
    CompanyProfile current();

    /** 显示用的企业名称：企业信息中的名称，未填写时为租户名称（未开启 SaaS 模式时可能为空） */
    String companyName();

    /** 当前是否小规模纳税人（进项税额计入成本） */
    default boolean smallScale() {
        return current().smallScale();
    }

    /** 当前的会计制度 */
    default AccountingStandard accountingStandard() {
        return current().accountingStandard();
    }
}
