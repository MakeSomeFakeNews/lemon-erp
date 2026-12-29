package com.lemon.erp.modules.scm.dto;

import java.math.BigDecimal;

/** 同一单据中每个订单行的实际成交金额。历史明细缺少原币金额时，按单据原币合计分摊 */
public record TradePosting(Long docId, Long orderItemId, Integer direction, BigDecimal qty,
                           BigDecimal amount, BigDecimal discountShare, BigDecimal lineDiscount,
                           BigDecimal amountFc, BigDecimal discountShareFc, BigDecimal docAmountFc,
                           BigDecimal exchangeRate, BigDecimal closeAdjust, BigDecimal closeAdjustNet,
                           BigDecimal taxAmount, Integer taxChanged, BigDecimal closeAdjustBase,
                           BigDecimal lineDiscountFc, Integer replenish, BigDecimal discountAdjust) {
}
