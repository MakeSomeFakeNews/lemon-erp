package com.lemon.erp.modules.scm.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 采购在途的一行
 *
 * @param date 预计到货日期：供应商承诺交期，没有时取明细、订单的交货日期，都没有时为空
 */
public record OpenReceipt(Long materialId, LocalDate date, BigDecimal qty, String orderNo) {
}
