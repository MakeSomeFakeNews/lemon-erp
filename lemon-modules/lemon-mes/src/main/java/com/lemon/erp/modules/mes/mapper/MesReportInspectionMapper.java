package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesReport;
import com.lemon.erp.modules.mes.entity.MesReportInspection;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 成品检验与报工的数量对应。调用前已锁定工单，查询都读取最新已提交的数据（FOR UPDATE） */
public interface MesReportInspectionMapper extends BaseMapper<MesReportInspection> {

    /** 锁定工单，串行处理同一工单的报工、撤销和成品检验 */
    int lockWorkOrder(@Param("woId") Long woId);

    /** 工单的数量对应，按报工先后 */
    List<MesReportInspection> selectByWo(@Param("woId") Long woId);

    /** 工单的成品检验单，按先后；含判定可以入库的数量 {@link MesInspection#getPassedQty()} */
    List<MesInspection> selectFqc(@Param("woId") Long woId);

    /** 工单末道工序有合格数量的报工，只含 ID、合格数量，按先后 */
    List<MesReport> selectLastOpReports(@Param("woId") Long woId);
}
