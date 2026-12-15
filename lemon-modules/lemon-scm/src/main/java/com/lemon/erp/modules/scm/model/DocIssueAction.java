package com.lemon.erp.modules.scm.model;

/**
 * 待处理事项的处理记录动作（字典 scm_doc_issue_action）
 */
public enum DocIssueAction {
    /** 登记为事项（新增时或由备注标记） */
    CREATE,
    /** 指派负责人 */
    ASSIGN,
    /** 处理记录：待处理变为处理中 */
    PROCESS,
    /** 完成 */
    FINISH,
    /** 取消（误登记、客户撤回等） */
    CANCEL,
    /** 重新打开 */
    REOPEN
}
