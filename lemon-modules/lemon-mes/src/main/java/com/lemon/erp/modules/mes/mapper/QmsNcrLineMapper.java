package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

public interface QmsNcrLineMapper extends BaseMapper<QmsNcrLine> {

    List<QmsNcrLine> selectByNcrs(@Param("ncrIds") Collection<Long> ncrIds);

    int insertBatch(@Param("list") List<QmsNcrLine> list);
}
