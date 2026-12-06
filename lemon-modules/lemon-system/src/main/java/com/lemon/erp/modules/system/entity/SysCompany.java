package com.lemon.erp.modules.system.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.company.TaxpayerType;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 企业基本信息：每个租户一行，读取经过 framework 的 CompanyProfileProvider（SysCompanyService）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("sys_company")
public class SysCompany extends BaseEntity {

    /** 企业名称，为空时显示租户名称 */
    private String name;

    /** 纳税人识别号 / 统一社会信用代码 */
    private String taxNo;

    /** 法定代表人 */
    private String legalPerson;

    /** 注册地址 */
    private String address;

    private String phone;

    /** 开户行 */
    private String bankName;

    /** 银行账号 */
    private String bankAccount;

    private TaxpayerType taxpayerType;

    private AccountingStandard accountingStandard;
}
