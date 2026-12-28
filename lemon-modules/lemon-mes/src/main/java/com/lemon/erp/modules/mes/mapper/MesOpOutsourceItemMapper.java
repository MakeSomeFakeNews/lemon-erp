package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesOpOutsourceItem;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

public interface MesOpOutsourceItemMapper extends BaseMapper<MesOpOutsourceItem> {

    List<MesOpOutsourceItem> selectByOrder(@Param("orderId") Long orderId);

    int insertBatch(@Param("list") List<MesOpOutsourceItem> list);

    /**
     * 按增量更新各数量（撤销时为负数）。更新后在加工商处的数量、各数量不能为负，净发出（发出 − 未加工退回）不超过委外数量，否则返回 0
     */
    int move(@Param("id") Long id, @Param("sent") BigDecimal sent, @Param("good") BigDecimal good, @Param("scrap") BigDecimal scrap,
             @Param("returned") BigDecimal returned, @Param("checking") BigDecimal checking);
}
