package com.lemon.erp.modules.mes.dto;

import java.math.BigDecimal;

/**
 * 完工入库时自动扣料（倒冲）的一种物料
 *
 * @param qty       本次需要扣的数量
 * @param available 倒冲仓库的可用数量（不含冻结、已过期批次、不良品位）
 */
public record BackflushLine(Long materialId, String materialCode, String materialName, String unit, Long warehouseId, String warehouseName,
                            BigDecimal qty, BigDecimal available) {

    public boolean isShort() {
        return available.compareTo(qty) < 0;
    }
}
