package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesOpOutsourceLog;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

public interface MesOpOutsourceLogMapper extends BaseMapper<MesOpOutsourceLog> {

    List<MesOpOutsourceLog> selectByOrder(@Param("orderId") Long orderId);

    /** 收回待检的数量处理为合格 / 报废，其余（退回加工商重做）只扣减待检；待检数量不足时返回 0 */
    int settleChecking(@Param("id") Long id, @Param("qty") BigDecimal qty, @Param("good") BigDecimal good, @Param("scrap") BigDecimal scrap);
}
