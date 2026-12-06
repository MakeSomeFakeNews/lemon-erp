package com.lemon.erp.framework.company;

/**
 * 切换会计制度时由业务模块校验并处理（财务模块按所选制度重新初始化会计科目表，{@code FinAccountTemplateService}）。
 * 系统模块保存企业信息时，在同一事务中先对全部实现调用 {@link #checkStandardChange}，再调用 {@link #applyStandardChange}
 */
public interface AccountingStandardHandler {

    /** 校验能否切换到 target（如已有凭证时不能切换），不能时抛 BizException */
    void checkStandardChange(AccountingStandard target);

    /** 切换到 target：如按所选制度重新初始化科目表 */
    void applyStandardChange(AccountingStandard target);
}
