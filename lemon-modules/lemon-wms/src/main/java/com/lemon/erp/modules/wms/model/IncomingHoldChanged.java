package com.lemon.erp.modules.wms.model;

import java.math.BigDecimal;

/** 采购退货或手工放行减少待检冻结时，在同一事务内同步剩余送检批量 */
public record IncomingHoldChanged(String sourceNo, Long materialId, String batchNo, Long supplierId, BigDecimal pendingQty) {
}
