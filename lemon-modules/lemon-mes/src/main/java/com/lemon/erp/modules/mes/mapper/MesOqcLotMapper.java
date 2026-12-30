package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.mes.entity.MesOqcLot;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

public interface MesOqcLotMapper extends BaseMapper<MesOqcLot> {

    /** 调用前已锁定发货通知。出库预检只读本单结论，不提前锁定台账 */
    List<MesOqcLot> selectByDelivery(@Param("deliveryNo") String deliveryNo, @Param("lock") boolean lock);

    /** 仍由检验单放行的记录，数量管理按空串匹配后再核对库存位置。已按顺序锁定通知和物料 */
    List<MesOqcLot> selectReleased(@Param("materialId") Long materialId, @Param("deliveries") Collection<String> deliveries,
                                   @Param("serials") Collection<String> serials);

    /** 同租户、同物料的全部有效冻结，包含已经换下的实物。调用前已锁定物料 */
    List<MesOqcLot> selectHolds(@Param("materialId") Long materialId, @Param("lock") boolean lock);
}
