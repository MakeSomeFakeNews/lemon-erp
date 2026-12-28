package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface MesOqcLotMapper extends BaseMapper<MesOqcLot> {

    /** 发货通知的台账，按先后（锁定，读取最新的记录）。调用前已锁定发货通知 */
    List<MesOqcLot> selectByDelivery(@Param("deliveryNo") String deliveryNo);
}
