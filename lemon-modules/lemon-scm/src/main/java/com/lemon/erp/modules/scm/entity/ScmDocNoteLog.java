package com.lemon.erp.modules.scm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.scm.model.DocIssueAction;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 待处理事项的处理记录（登记、指派、处理、完成、取消、重新打开），完成后保留
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_doc_note_log")
public class ScmDocNoteLog extends BaseEntity {

    private Long noteId;

    private DocIssueAction action;

    private String content;

    /** 操作人 */
    private Long userId;

    /** 指派（含登记时指定）的负责人 */
    private Long assigneeId;

    @TableField(exist = false)
    private String userName;

    /** 指派时的负责人名称 */
    @TableField(exist = false)
    private String assigneeName;
}
