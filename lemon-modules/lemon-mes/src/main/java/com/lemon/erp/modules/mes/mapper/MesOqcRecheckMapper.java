package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesOqcRecheck;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface MesOqcRecheckMapper extends BaseMapper<MesOqcRecheck> {

    /** 发货通知的复检来源，新的在前（锁定，读取最新的记录）。调用前已锁定发货通知 */
    List<MesOqcRecheck> selectByDelivery(@Param("deliveryNo") String deliveryNo);
}
