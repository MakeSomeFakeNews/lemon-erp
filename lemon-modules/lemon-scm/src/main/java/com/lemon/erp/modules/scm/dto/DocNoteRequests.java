package com.lemon.erp.modules.scm.dto;

import com.lemon.erp.modules.scm.model.DocIssueMine;
import com.lemon.erp.modules.scm.model.DocIssueStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 单据备注、待处理事项的请求和查询条件
 */
public final class DocNoteRequests {

    private DocNoteRequests() {
    }

    /**
     * 追加 / 修改备注
     *
     * @param lineId     关联的明细行（为空表示整张单据），必须属于该单据
     * @param content    备注内容
     * @param issueType  事项类型（业务字典 scm_doc_issue_type），填写时登记为待处理事项，为空是普通备注
     * @param assigneeId 事项负责人，选填
     */
    public record NoteRequest(
            Long lineId,
            @NotBlank(message = "{scm.valid.noteContentRequired}") @Size(max = 1000, message = "{scm.valid.noteContentTooLong}") String content,
            String issueType,
            Long assigneeId) {
    }

    /**
     * 事项处理：处理记录、指派、完成、取消、重新打开
     *
     * @param content    处理说明（处理记录、取消、重新打开必填）
     * @param assigneeId 指派的负责人（指派时必填）
     */
    public record ActionRequest(
            @Size(max = 1000, message = "{scm.valid.noteContentTooLong}") String content,
            Long assigneeId) {
    }

    /**
     * 待处理事项列表的查询条件
     *
     * @param keyword    单据号、内容、商品编码或名称，模糊匹配
     * @param issueType  事项类型
     * @param status     状态，为空时按 active 过滤
     * @param active     true 只看未完成（待处理、处理中），false 只看已完成、已取消，为空不限
     * @param customerId 客户（客户资料中的「待处理事项」）
     * @param supplierId 供应商
     * @param bizType    业务类型（单据种类）
     * @param mine       ASSIGNED 我负责的 / CREATED 我登记的（不受单据数据权限限制）
     */
    public record IssueQuery(String keyword, String issueType, DocIssueStatus status, Boolean active, Long customerId, Long supplierId,
                             String bizType, DocIssueMine mine) {
    }
}
