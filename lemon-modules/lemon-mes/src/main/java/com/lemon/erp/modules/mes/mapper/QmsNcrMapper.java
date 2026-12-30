package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.model.NcrStatus;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface QmsNcrMapper extends BaseMapper<QmsNcr> {

    IPage<QmsNcr> selectPageList(IPage<QmsNcr> page, @Param("status") NcrStatus status, @Param("keyword") String keyword);

    List<String> selectClosedInspections(@Param("inspectionNos") List<String> inspectionNos);

    List<QmsNcr> selectInspectionNcrNos(@Param("inspectionNos") List<String> inspectionNos);

    QmsNcr selectDetail(@Param("id") Long id);

    /** 服务工单转入的 */
    List<QmsNcr> selectByTicket(@Param("ticketId") Long ticketId);

    /** 锁定并读取最新的记录，只含本表字段；涉及工单的先锁定工单 */
    QmsNcr selectForUpdate(@Param("id") Long id);
}
