package com.lemon.erp.modules.fin.dto;

import java.math.BigDecimal;
import java.util.List;

/** 按单据预览实际借贷方向，金额为本位币。 */
public record BillVoucherPreview(Long billId, String billNo, List<Entry> entries) {

    public record Entry(String accountCode, String accountName, BigDecimal debit, BigDecimal credit) {
    }
}
