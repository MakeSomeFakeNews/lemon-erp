package com.lemon.erp.modules.fin.model;

import com.lemon.erp.framework.company.AccountingStandard;

/**
 * 预置科目编码在不同会计制度下的对应：程序中写的预置编码（{@link AccountRole} 的默认科目、财务报表的取数科目、费用科目前缀等）
 * 一律按《企业会计准则》，《小企业会计准则》下按这里换算。
 * <p>
 * 两种制度的资产、负债类编码基本一致；所有者权益、成本、损益类的一级编码首位依次小 1
 * （实收资本 4001 → 3001、本年利润 4103 → 3103、生产成本 5001 → 4001、制造费用 5101 → 4101、合同履约成本 5401 → 工程施工 4401、
 * 主营业务收入 6001 → 5001、主营业务成本 6401 → 5401、管理费用 6602 → 5602 等，下级科目随一级科目换算）；
 * 小企业会计准则没有合同负债（2205），对应预收账款（2203）
 */
public final class AccountCodes {

    /** 企业会计准则的合同负债 */
    private static final String CONTRACT_LIABILITY = "2205";
    /** 小企业会计准则中合同负债对应的预收账款 */
    private static final String ADVANCE_RECEIVED = "2203";

    private AccountCodes() {
    }

    /**
     * 企业会计准则的编码（或编码前缀）在 standard 下的编码
     */
    public static String of(AccountingStandard standard, String enterpriseCode) {
        if (standard != AccountingStandard.SMALL_BUSINESS || enterpriseCode == null || enterpriseCode.isEmpty()) {
            return enterpriseCode;
        }
        if (enterpriseCode.startsWith(CONTRACT_LIABILITY)) {
            return ADVANCE_RECEIVED + enterpriseCode.substring(CONTRACT_LIABILITY.length());
        }
        char first = enterpriseCode.charAt(0);
        return first >= '4' && first <= '6' ? (char) (first - 1) + enterpriseCode.substring(1) : enterpriseCode;
    }

    /**
     * standard 下的编码对应的企业会计准则编码（{@link #of} 的逆运算，预收账款仍为预收账款）
     */
    public static String toEnterprise(AccountingStandard standard, String code) {
        if (standard != AccountingStandard.SMALL_BUSINESS || code == null || code.isEmpty()) {
            return code;
        }
        char first = code.charAt(0);
        return first >= '3' && first <= '5' ? (char) (first + 1) + code.substring(1) : code;
    }

    /** 科目编码从 from 制度换算到 to 制度（重新初始化科目表时对应资金账户、收支类别的科目） */
    public static String convert(AccountingStandard from, AccountingStandard to, String code) {
        return from == to ? code : of(to, toEnterprise(from, code));
    }
}
