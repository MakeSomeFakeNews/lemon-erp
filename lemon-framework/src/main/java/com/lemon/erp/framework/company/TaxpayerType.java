package com.lemon.erp.framework.company;

/**
 * 增值税纳税人类型（企业信息）
 */
public enum TaxpayerType {
    /** 一般纳税人：进项税额可以抵扣，记「应交税费—应交增值税（进项税额）」，月末与销项税额相抵 */
    GENERAL,
    /** 小规模纳税人：进项税额不能抵扣，计入存货 / 资产 / 费用成本；销项税额记「应交税费—应交增值税（小规模纳税人）」 */
    SMALL
}
