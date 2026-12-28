package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesEquipmentCheckItem;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface MesEquipmentCheckItemMapper extends BaseMapper<MesEquipmentCheckItem> {

    int insertBatch(@Param("list") List<MesEquipmentCheckItem> list);
}
