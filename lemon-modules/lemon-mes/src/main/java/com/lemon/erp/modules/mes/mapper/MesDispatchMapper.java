package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.mes.dto.DispatchCandidate;
import com.lemon.erp.modules.mes.dto.DispatchRequests;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface MesDispatchMapper extends BaseMapper<MesDispatch> {

    IPage<MesDispatch> selectPageList(IPage<MesDispatch> page, @Param("q") DispatchRequests.Query query, @Param("today") LocalDate today);

    /** 派给本人或本人所在班组的任务；done 为 false 时只看待完成的 */
    IPage<MesDispatch> selectMine(IPage<MesDispatch> page, @Param("userId") Long userId, @Param("deptId") Long deptId, @Param("done") boolean done,
                                  @Param("keyword") String keyword, @Param("today") LocalDate today);

    MesDispatch selectDetail(@Param("id") Long id, @Param("today") LocalDate today);

    /** 可派工的工序；opIds 不为空时只查这些工序（不管是否还有可派数量） */
    List<DispatchCandidate> selectCandidates(@Param("keyword") String keyword, @Param("workCenterId") Long workCenterId,
                                             @Param("opIds") Collection<Long> opIds, @Param("limit") int limit);

    /**
     * 直接按工单报工时对应的派工：派给操作员本人的优先，其次是所在班组的；再依次按计划日期与报工日期相同、班次相同、计划日期先后
     *
     * @param shiftId     报工的班次，不分班次时为空
     * @param shiftStrict 班次由报工人指定：不计入其他班次的派工（没有指定班次的派工不受限制）
     */
    List<Long> selectMatch(@Param("opId") Long opId, @Param("userId") Long userId, @Param("date") LocalDate date,
                           @Param("shiftId") Long shiftId, @Param("shiftStrict") boolean shiftStrict);

    /** 锁定并读取最新的派工，只含本表字段 */
    MesDispatch selectForUpdate(@Param("id") Long id);

    /** 累计完成数量并更新状态，撤销报工时为负数 */
    int addDone(@Param("id") Long id, @Param("good") BigDecimal good, @Param("scrap") BigDecimal scrap, @Param("hours") BigDecimal hours);

    /** 启用的内部用户；deptIds 不为空时按部门查，否则按用户 ID 查 */
    List<Long> selectActiveUsers(@Param("userIds") Collection<Long> userIds, @Param("deptIds") Collection<Long> deptIds);
}
