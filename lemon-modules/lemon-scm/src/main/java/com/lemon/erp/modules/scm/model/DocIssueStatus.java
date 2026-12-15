package com.lemon.erp.modules.scm.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * 单据备注中「待处理事项」的状态（字典 scm_doc_issue_status）：待处理 → 处理中 → 已完成 / 已取消，
 * 已完成、已取消的可以重新打开（回到处理中），处理过程记录在 scm_doc_note_log 中
 */
public enum DocIssueStatus {
    /** 待处理 */
    OPEN,
    /** 处理中 */
    PROCESSING,
    /** 已完成 */
    DONE,
    /** 已取消 */
    CANCELLED;

    /** 未完成：客户资料的「待处理事项」、首页待办、暂缓发货的控制只看这些状态 */
    public static final Set<DocIssueStatus> ACTIVE = Collections.unmodifiableSet(EnumSet.of(OPEN, PROCESSING));

    public boolean isActive() {
        return ACTIVE.contains(this);
    }
}
