package com.lemon.erp.modules.scm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.IssueQuery;
import com.lemon.erp.modules.scm.entity.ScmDocNote;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface ScmDocNoteMapper extends BaseMapper<ScmDocNote> {

    /** 一张单据（或客户）上的全部备注，新的在前 */
    List<ScmDocNote> selectByBiz(@Param("bizType") String bizType, @Param("bizId") Long bizId);

    ScmDocNote selectDetail(@Param("id") Long id);

    /**
     * 待处理事项列表（只含标记了事项类型的备注），未完成的在前
     *
     * @param assignedTo 我负责的：负责人
     * @param createdBy  我登记的：登记人
     */
    Page<ScmDocNote> selectIssuePage(Page<ScmDocNote> page, @Param("q") IssueQuery q, @Param("assignedTo") Long assignedTo,
                                     @Param("createdBy") Long createdBy);

    /**
     * 往来对账单中出入库单相关的备注：备注所在单据是该出入库单，或备注登记在其来源订单（订单、发货通知）上；refNo 为出入库单号
     *
     * @param customer true 按客户，false 按供应商
     */
    List<ScmDocNote> selectForTradeDocs(@Param("customer") boolean customer, @Param("partnerId") Long partnerId,
                                        @Param("docNos") Collection<String> docNos);

    /** 客户或订单上未完成的某类事项（暂缓发货），不按数据权限过滤 */
    List<ScmDocNote> selectActiveIssues(@Param("issueType") String issueType, @Param("customerId") Long customerId,
                                        @Param("orderId") Long orderId);

    /** 首页待办：我负责的、我登记的（且不是我负责的）未完成事项数 */
    Map<String, Object> selectTodoCounts(@Param("userId") Long userId);
}
