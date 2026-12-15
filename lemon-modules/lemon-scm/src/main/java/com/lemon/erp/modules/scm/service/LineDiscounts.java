package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static com.lemon.erp.modules.scm.model.ScmConstants.amount;

/**
 * 明细行折扣（纯计算，含税口径，金额为单据币种）：按 单价（折前）+ 折扣率或折扣额 计算折后单价。
 * <ul>
 *     <li>折扣率（%，如 10 表示优惠 10%、即九折）：折后单价 = round4(单价 × (100 − 折扣率) / 100)；</li>
 *     <li>折扣额（本行合计）：折后单价 = round4((round2(数量 × 单价) − 折扣额) / 数量)；</li>
 *     <li>两者都填时按折扣率；行金额仍按 数量 × 折后单价（与其他明细一致），实际折扣额 = round2(数量 × 单价) − 行金额，
 *     数量很大时与录入的折扣额可能相差几分；只填折扣额时折扣率按 实际折扣额 / 折前金额 计算（2 位小数）。</li>
 * </ul>
 * 行折扣在促销、返利抵扣、整单优惠之前（先行折扣，再促销，再返利，最后整单优惠按折后金额分摊）
 */
public final class LineDiscounts {

    private LineDiscounts() {
    }

    /**
     * @param price    折后单价（4 位小数）
     * @param origPrice 折前单价，没有折扣时为空
     * @param rate     折扣率（%），没有折扣时为空
     * @param discount 实际折扣额（2 位小数），没有折扣时为 0
     */
    public record Result(BigDecimal price, BigDecimal origPrice, BigDecimal rate, BigDecimal discount) {

        public boolean discounted() {
            return origPrice != null;
        }
    }

    /** 是否录入了折扣（折扣率或折扣额大于 0） */
    public static boolean present(BigDecimal rate, BigDecimal amount) {
        return rate != null && rate.signum() > 0 || amount != null && amount.signum() > 0;
    }

    /**
     * @param qty    数量（大于 0）
     * @param price  折前单价
     * @param rate   折扣率（0 ~ 100），可为空
     * @param amount 折扣额（不小于 0、不超过折前金额），可为空
     */
    public static Result apply(BigDecimal qty, BigDecimal price, BigDecimal rate, BigDecimal amount) {
        if (!present(rate, amount)) {
            return new Result(price, null, null, BigDecimal.ZERO);
        }
        if (rate != null && (rate.signum() < 0 || rate.compareTo(Decimals.HUNDRED) > 0)) {
            throw new BizException("scm.error.lineDiscountRateInvalid");
        }
        if (amount != null && amount.signum() < 0) {
            throw new BizException("scm.error.lineDiscountAmountInvalid");
        }
        BigDecimal gross = amount(qty, price);
        BigDecimal net;
        BigDecimal r = rate != null && rate.signum() > 0 ? rate.setScale(2, RoundingMode.HALF_UP) : null;
        if (r != null) {
            net = price.multiply(Decimals.HUNDRED.subtract(r)).divide(Decimals.HUNDRED, 4, RoundingMode.HALF_UP);
        } else {
            BigDecimal off = Decimals.money(amount);
            if (off.compareTo(gross) > 0) {
                throw new BizException("scm.error.lineDiscountExceedsAmount", gross.stripTrailingZeros().toPlainString());
            }
            net = qty.signum() == 0 ? price : gross.subtract(off).divide(qty, 4, RoundingMode.HALF_UP);
        }
        BigDecimal discount = gross.subtract(amount(qty, net));
        if (discount.signum() < 0) {
            discount = BigDecimal.ZERO;
        }
        if (r == null) {
            r = gross.signum() == 0 ? BigDecimal.ZERO : discount.multiply(Decimals.HUNDRED).divide(gross, 2, RoundingMode.HALF_UP);
        }
        return new Result(net, price, r, discount);
    }
}
