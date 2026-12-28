package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.QmsInspectionDefect;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface QmsInspectionDefectMapper extends BaseMapper<QmsInspectionDefect> {

    int insertBatch(@Param("list") List<QmsInspectionDefect> list);
}
