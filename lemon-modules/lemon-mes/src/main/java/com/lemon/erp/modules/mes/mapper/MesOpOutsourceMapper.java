package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.mes.dto.OpOutsourceRequests;
import com.lemon.erp.modules.mes.dto.OpOutsourceViews;
import com.lemon.erp.modules.mes.entity.MesOpOutsource;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

public interface MesOpOutsourceMapper extends BaseMapper<MesOpOutsource> {

    IPage<MesOpOutsource> selectPageList(IPage<MesOpOutsource> page, @Param("q") OpOutsourceRequests.Query query, @Param("today") LocalDate today);

    MesOpOutsource selectDetail(@Param("id") Long id, @Param("today") LocalDate today);

    /**
     * 已下达、生产中工单的工序及未完成委外单已安排的数量
     *
     * @param all 包括工艺路线没有设置委外的工序（临时委外）
     */
    List<OpOutsourceViews.Candidate> selectCandidates(@Param("supplierId") Long supplierId, @Param("keyword") String keyword,
                                                      @Param("all") boolean all, @Param("excludeOrderId") Long excludeOrderId,
                                                      @Param("opIds") List<Long> opIds, @Param("limit") int limit);

    IPage<OpOutsourceViews.AtSupplier> selectAtSupplier(IPage<OpOutsourceViews.AtSupplier> page, @Param("q") OpOutsourceRequests.Query query,
                                                        @Param("today") LocalDate today);

    /** 锁定并读取最新的记录，只含本表字段；涉及工单的先锁定工单 */
    MesOpOutsource selectForUpdate(@Param("id") Long id);
}
