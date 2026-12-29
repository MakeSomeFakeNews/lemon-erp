package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.scm.dto.TradePosting;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.lemon.erp.modules.scm.service.OrderLineAmounts.portion;

/** 行折扣的履约台账。退款不恢复合同的可执行数量和折扣，补收、补发同时恢复两者。 */
final class TradeLineDiscounts {
    private TradeLineDiscounts() {
    }

    record Amounts(BigDecimal base, BigDecimal original) {
        static final Amounts ZERO = new Amounts(BigDecimal.ZERO, BigDecimal.ZERO);

        Amounts add(Amounts other) {
            return new Amounts(base.add(other.base), original.add(other.original));
        }
    }

    static BigDecimal original(TradePosting posting) {
        return posting.lineDiscountFc() != null ? posting.lineDiscountFc()
                : posting.lineDiscount().divide(posting.exchangeRate(), 2, RoundingMode.HALF_UP);
    }

    /** 一笔补收、补发的退货冲减的行折扣 */
    private record Returned(BigDecimal qty, Amounts amounts) {
    }

    /** 各订单行已执行的行折扣，以及待补回的退货当时冲减的部分 */
    static final class Executed {
        private final Map<Long, Amounts> used = new HashMap<>();
        private final Map<Long, Deque<Returned>> returned = new HashMap<>();

        BigDecimal original(Long orderItemId) {
            return used.getOrDefault(orderItemId, Amounts.ZERO).original();
        }

        /** 尚未补回 openQty 时对应的折扣：先退的先补回，剩下的是最近几次退货的。分批补回按前后两个余额之差恢复，合计等于退货时冲减的金额 */
        private Amounts open(ScmOrderItem item, BigDecimal openQty) {
            BigDecimal left = openQty;
            Amounts sum = Amounts.ZERO;
            for (Returned r : returned.getOrDefault(item.getId(), new ArrayDeque<>())) {
                if (left.signum() <= 0) {
                    break;
                }
                BigDecimal qty = left.min(r.qty());
                sum = sum.add(new Amounts(portion(r.amounts().base(), qty, r.qty()), portion(r.amounts().original(), qty, r.qty())));
                left = left.subtract(qty);
            }
            return sum;
        }

        /** 本批数量已回写、待补回余额尚未扣减。先恢复退货时冲减的折扣，其余按剩余合同量分摊，两币分别计算，末批取余。 */
        Amounts allocate(ScmOrderItem item, BigDecimal qty, BigDecimal rate) {
            Amounts past = used.getOrDefault(item.getId(), Amounts.ZERO);
            BigDecimal openQty = Decimals.nz(item.getReplenishOpenQty());
            BigDecimal restored = qty.min(openQty);
            Amounts open = open(item, openQty);
            Amounts after = open(item, openQty.subtract(restored));
            BigDecimal own = qty.subtract(restored);
            BigDecimal total = Decimals.nz(item.getDiscountAmount());
            BigDecimal contract = item.getQty().subtract(OrderLineAmounts.shippedQty(item)).add(qty).subtract(openQty);
            Amounts delta = new Amounts(open.base().subtract(after.base()), open.original().subtract(after.original()))
                    .add(new Amounts(portion(Decimals.money(total.multiply(rate)).subtract(past.base()).subtract(open.base()), own, contract),
                            portion(total.subtract(past.original()).subtract(open.original()), own, contract)));
            used.put(item.getId(), past.add(delta));
            return delta;
        }
    }

    /** @param rows 按单据顺序 */
    static Executed executed(List<TradePosting> rows) {
        Executed result = new Executed();
        for (TradePosting row : rows) {
            if (row.direction() < 0 && row.replenish() != 1) {
                continue;
            }
            Amounts amounts = new Amounts(row.lineDiscount(), original(row));
            if (row.direction() < 0) {
                result.returned.computeIfAbsent(row.orderItemId(), k -> new ArrayDeque<>()).addFirst(new Returned(row.qty(), amounts));
            }
            BigDecimal sign = BigDecimal.valueOf(row.direction());
            result.used.merge(row.orderItemId(), new Amounts(amounts.base().multiply(sign), amounts.original().multiply(sign)), Amounts::add);
        }
        return result;
    }
}
