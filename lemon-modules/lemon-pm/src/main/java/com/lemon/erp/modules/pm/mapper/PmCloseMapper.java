package com.lemon.erp.modules.pm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.pm.entity.PmRevenue;
import com.lemon.erp.modules.pm.entity.PmProject;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 项目月结：入账的人工、费用和完工百分比确认收入
 */
public interface PmCloseMapper extends BaseMapper<PmRevenue> {

    /** 仅用于确定要锁的项目，实际入账明细在锁定项目后取得 */
    List<Long> selectUnpostedLabor(@Param("end") LocalDate end);

    List<Long> selectUnpostedExpense(@Param("end") LocalDate end);

    /** 锁定待入账成本涉及的项目和可确认收入的项目 */
    List<PmProject> lockProjects(@Param("ids") Collection<Long> ids);

    /** 仅锁定本批删除或冲销所涉及的项目，顺序与月结一致 */
    List<PmProject> lockAffectedProjects(@Param("ids") Collection<Long> ids);

    /** 核算已持有期间锁，不等待正在反向撤销的项目和凭证 */
    List<Long> lockValuationProjects(@Param("ids") Collection<Long> ids);

    List<Long> lockClosingDrafts(@Param("ids") Collection<Long> ids);

    /** 当前读，包含等待项目锁期间新提交的后续月结和同月增量 */
    List<PmRevenue> lockHistory(@Param("ids") Collection<Long> ids);

    /** 锁定项目后读取已结到后期的项目，避免倒序确认 */
    List<Long> selectLaterProjects(@Param("ids") Collection<Long> ids, @Param("period") int period);

    /** 截至期末已审批、尚未入账的工时及费用，保留原始明细 ID */
    List<Map<String, Object>> selectLaborLines(@Param("ids") Collection<Long> ids, @Param("end") LocalDate end);

    List<Map<String, Object>> selectExpenseLines(@Param("ids") Collection<Long> ids, @Param("end") LocalDate end);

    /** 历史已入账人工、费用及领料成本，与已确认的收入、已结转的成本 */
    List<Map<String, Object>> selectRecognition(@Param("ids") Collection<Long> ids, @Param("end") LocalDate end,
                                                @Param("period") int period);

    int markTimesheets(@Param("voucherId") Long voucherId, @Param("projectId") Long projectId, @Param("ids") List<Long> ids);

    int markCosts(@Param("voucherId") Long voucherId, @Param("projectId") Long projectId, @Param("ids") List<Long> ids);

    List<PmRevenue> selectByProject(@Param("projectId") Long projectId);
}
