package com.lemon.erp.modules.wms.model;

import java.math.BigDecimal;
import java.util.List;

/**
 * 冻结 / 解冻的一行库存
 *
 * @param locationId 库位，0 为未指定
 * @param batchNo    批次号，未启用批次管理为空串
 * @param qty        数量（正数）
 * @param serialNos  对应的序列号，非序列号物料或不区分实物时为空
 */
public record HoldLine(Long warehouseId, long locationId, Long materialId, String batchNo, BigDecimal qty, List<String> serialNos) {

    public HoldLine(Long warehouseId, long locationId, Long materialId, String batchNo, BigDecimal qty) {
        this(warehouseId, locationId, materialId, batchNo, qty, List.of());
    }
}
