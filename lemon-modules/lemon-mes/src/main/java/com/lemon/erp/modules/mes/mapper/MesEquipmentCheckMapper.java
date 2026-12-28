package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.mes.dto.EquipmentCheckRequests;
import com.lemon.erp.modules.mes.dto.EquipmentCheckViews;
import com.lemon.erp.modules.mes.entity.MesEquipmentCheck;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.util.List;

public interface MesEquipmentCheckMapper extends BaseMapper<MesEquipmentCheck> {

    IPage<MesEquipmentCheck> selectPageList(IPage<MesEquipmentCheck> page, @Param("q") EquipmentCheckRequests.Query query);

    MesEquipmentCheck selectDetail(@Param("id") Long id);

    /** 设置了点检项目、没有报废的设备和指定日期最近一次点检 */
    List<EquipmentCheckViews.Today> selectToday(@Param("date") LocalDate date, @Param("keyword") String keyword,
                                                @Param("workCenterId") Long workCenterId);

    /** 期间内各设备每天的点检结果 */
    List<EquipmentCheckViews.DayResult> selectDays(@Param("begin") LocalDate begin, @Param("end") LocalDate end);
}
