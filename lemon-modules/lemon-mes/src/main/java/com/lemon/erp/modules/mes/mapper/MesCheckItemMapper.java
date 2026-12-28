package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesCheckItem;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface MesCheckItemMapper extends BaseMapper<MesCheckItem> {

    int insertBatch(@Param("list") List<MesCheckItem> list);
}
