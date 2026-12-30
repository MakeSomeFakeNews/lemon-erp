package com.lemon.erp.modules.wms.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.modules.wms.entity.WmsReservation;
import com.lemon.erp.modules.wms.entity.WmsStock;
import com.lemon.erp.modules.wms.model.ReservationSource;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface WmsReservationMapper extends BaseMapper<WmsReservation> {

    Page<WmsReservation> selectPageList(Page<WmsReservation> page, @Param("warehouseId") Long warehouseId,
                                        @Param("keyword") String keyword, @Param("sourceNo") String sourceNo);

    List<WmsReservation> selectBySource(@Param("sourceType") ReservationSource sourceType, @Param("sourceId") Long sourceId);

    /** 仓库中各物料的可用库存（库存 - 冻结）与预留：[{materialId, available, reserved}] */
    List<Map<String, Object>> selectFree(@Param("warehouseId") Long warehouseId, @Param("materialIds") Collection<Long> materialIds);

    /** 写操作按仓库、物料直接读取库存和预留明细，避免汇总子查询使用旧快照 */
    List<WmsStock> selectStockForUpdate(@Param("warehouseId") Long warehouseId, @Param("materialIds") Collection<Long> materialIds);

    List<WmsReservation> selectReservedForUpdate(@Param("warehouseId") Long warehouseId, @Param("materialIds") Collection<Long> materialIds);

    /** 按主键顺序锁定来源明细在全部仓库的剩余预留 */
    List<WmsReservation> selectItemForUpdate(@Param("sourceType") ReservationSource sourceType, @Param("sourceItemId") Long sourceItemId);

    /** 核销指定数量，未足量时返回 0 */
    int consume(@Param("id") Long id, @Param("qty") BigDecimal qty);
}
