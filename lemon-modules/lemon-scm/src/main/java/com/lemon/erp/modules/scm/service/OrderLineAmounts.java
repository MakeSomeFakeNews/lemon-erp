package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.scm.dto.TradePosting;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import static com.lemon.erp.modules.scm.model.ScmConstants.amount;

/**
 * 订单行金额的分批计算与变更重新分摊（纯计算，金额均为订单币种的含税金额）。
 * <ul>
 *     <li>出入库：完成订单行的那一批（本次数量不少于未完成数量）取 订单行金额 − 已出入库金额（超出部分按单价加上），
 *     其余按 数量 × 单价，以剩余行金额按未完成数量分摊的金额为上限，保证累计金额精确等于订单行金额（整单优惠分摊后行金额不一定等于 数量 × 单价）；</li>
 *     <li>退货：按可退数量分摊实际剩余成交金额，最后一次取剩余金额。补发的退货扣减已出入库金额，
 *     补发时最后一批取回差额，退款的退货另计已退款金额；</li>
 *     <li>订单变更：已出入库的部分（数量、金额、已分摊的优惠）不变，未出入库的部分按变更后的单价计算，
 *     有整单优惠时把剩余的优惠按未出入库部分的金额比例重新分摊。</li>
 * </ul>
 */
public final class OrderLineAmounts {

    private OrderLineAmounts() {
    }

    /**
     * 出入库（非退货）本行金额
     *
     * @param item 订单行，回写数量之后重新读取的值：doneQty 已含本次数量，doneAmount 不含本次金额
     * @param qty  本次数量
     */
    public static BigDecimal outbound(ScmOrderItem item, BigDecimal qty) {
        if (item.getAmount() == null) {
            return amount(qty, item.getPrice());
        }
        if (unknownOpen(item)) {
            return replenished(item, qty, openBefore(item, qty));
        }
        // 先补回退货时冲减的余额，其余按合同，视同这次退货已经补齐
        Restored restored = restored(item, qty);
        BigDecimal rest = qty.subtract(restored.qty());
        return rest.signum() <= 0 ? restored.amount() : restored.amount().add(contract(item, qty, rest));
    }

    /** 合同未履约部分的金额，qty 为本次总数量（含补回的），rest 为其中按合同履约的数量 */
    private static BigDecimal contract(ScmOrderItem item, BigDecimal qty, BigDecimal rest) {
        BigDecimal byPrice = amount(rest, item.getPrice());
        BigDecimal remaining = openBefore(item, qty).subtract(Decimals.nz(item.getReplenishOpenQty()));
        if (remaining.signum() <= 0) {
            return byPrice;
        }
        BigDecimal left = item.getAmount().subtract(Decimals.nz(item.getDoneAmount())).subtract(Decimals.nz(item.getReplenishOpenAmount()))
                .max(BigDecimal.ZERO);
        if (rest.compareTo(remaining) >= 0) {
            return left.add(amount(rest.subtract(remaining), item.getPrice()));
        }
        // 保留中间批次按单价舍入、末批补差的规则。逐批进位时不能透支剩余金额。
        return byPrice.min(left.multiply(rest).divide(remaining, 2, RoundingMode.HALF_UP));
    }

    /**
     * 退货后待补回（补收、补发）余额的变化或其中一部分
     *
     * @param qty    数量
     * @param amount 退货时冲减的金额
     * @param share  退货时冲减的整单优惠分摊
     */
    public record Restored(BigDecimal qty, BigDecimal amount, BigDecimal share) {
        static final Restored NONE = new Restored(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    /** 升级前退货、还没有补回的：只知道数量，按累计金额推算 */
    private static boolean unknownOpen(ScmOrderItem item) {
        return item.getReplenishOpenQty() == null ? Decimals.nz(item.getReplenishQty()).signum() > 0
                : item.getReplenishOpenQty().signum() > 0 && item.getReplenishOpenAmount() == null;
    }

    /** 本次出入库中补回之前退货的部分，按退货时冲减的金额恢复，分批时最后一批取余 */
    private static Restored restored(ScmOrderItem item, BigDecimal qty) {
        BigDecimal open = Decimals.nz(item.getReplenishOpenQty());
        if (open.signum() <= 0) {
            return Restored.NONE;
        }
        BigDecimal take = qty.min(open);
        return new Restored(take, portion(Decimals.nz(item.getReplenishOpenAmount()), take, open),
                portion(Decimals.nz(item.getReplenishOpenShare()), take, open));
    }

    /** 过账后待补回余额的变化：补发的退货增加，出入库按补回的部分减少 */
    static Restored openChange(ScmOrderItem item, BigDecimal qty, Pricing pricing, boolean returns, boolean replenish) {
        if (returns) {
            return replenish ? new Restored(qty, pricing.amount(), pricing.discountShare()) : Restored.NONE;
        }
        Restored r = restored(item, qty);
        return new Restored(r.qty().negate(), r.amount().negate(), r.share().negate());
    }

    /** 视同待补回的数量已经补齐：没有改数量、单价的行在订单变更中按此计算，补回时仍恢复原金额 */
    static ScmOrderItem settled(ScmOrderItem item) {
        if (Decimals.nz(item.getReplenishOpenQty()).signum() <= 0 || item.getReplenishOpenAmount() == null) {
            return item;
        }
        ScmOrderItem s = new ScmOrderItem();
        s.setId(item.getId());
        s.setQty(item.getQty());
        s.setPrice(item.getPrice());
        s.setAmount(item.getAmount());
        s.setDiscountShare(item.getDiscountShare());
        s.setReplenishQty(item.getReplenishQty());
        s.setPricingBaseQty(item.getPricingBaseQty());
        s.setDoneQty(item.getDoneQty().add(item.getReplenishOpenQty()));
        s.setDoneAmount(Decimals.nz(item.getDoneAmount()).add(item.getReplenishOpenAmount()));
        s.setDoneShare(Decimals.nz(item.getDoneShare()).add(Decimals.nz(item.getReplenishOpenShare())));
        return s;
    }

    /** 本次出入库之前合同内未履约的数量。改价时已超收、超发的，合同金额包含当时全部已履约的数量 */
    private static BigDecimal openBefore(ScmOrderItem item, BigDecimal qty) {
        return item.getQty().max(Decimals.nz(item.getPricingBaseQty())).subtract(item.getDoneQty().subtract(qty))
                .add(Decimals.nz(item.getReplenishQty()));
    }

    /**
     * 升级前退货、没有记录冲减金额的补收、补发。退货按全部已履约数量的加权金额冲减，恢复的也是这部分余额，不能套用最后一次改价的单价：
     * 合同数量内按剩余金额分摊；达到或超过合同数量时，累计金额补到 行金额 + 超出数量 × 单价。
     * 已履约金额已经达到合同金额的（含超收部分，或旧版按改价后的单价多计），全部补齐时的应有金额减去已履约金额，按待补回数量分摊，
     * 分几批补回的合计一致，不会超过应有金额
     */
    private static BigDecimal replenished(ScmOrderItem item, BigDecimal qty, BigDecimal remaining) {
        BigDecimal done = Decimals.nz(item.getDoneAmount());
        BigDecimal rest = item.getAmount().subtract(done);
        BigDecimal value = qty.compareTo(remaining) < 0 ? rest.multiply(qty).divide(remaining, 2, RoundingMode.HALF_UP)
                : rest.add(amount(qty.subtract(remaining), item.getPrice()));
        if (value.signum() > 0 && rest.signum() > 0) {
            return value;
        }
        BigDecimal shipped = shippedQty(item).subtract(qty);
        if (item.getReplenishOpenQty() == null) {
            // 没有待补回数量的旧数据，按当前平均成交价
            return value.signum() > 0 ? value
                    : shipped.signum() <= 0 ? BigDecimal.ZERO : done.multiply(qty).divide(shipped, 2, RoundingMode.HALF_UP);
        }
        BigDecimal target = shipped.add(remaining);
        BigDecimal settled = shipped.add(item.getReplenishOpenQty()).max(target);
        BigDecimal left = item.getAmount().add(amount(settled.subtract(target), item.getPrice())).subtract(done).max(BigDecimal.ZERO);
        BigDecimal over = shipped.add(qty).subtract(settled).max(BigDecimal.ZERO);
        return portion(left, qty.min(item.getReplenishOpenQty()), item.getReplenishOpenQty()).add(amount(over, item.getPrice()));
    }

    /**
     * 退货本行金额
     *
     * @param item 订单行，回写退货数量之后重新读取的值：returnQty 已含本次数量，金额不含本次
     * @param qty  本次退货数量
     */
    public static BigDecimal returned(ScmOrderItem item, BigDecimal qty) {
        // 变更后的单价只适用于未执行部分。退货没有指定原出入库批次，按剩余实收发金额加权分摊。
        // 只有缺少历史金额时才按单价估算，零余额（含赠品、尾差已退完）不得再次计价。
        BigDecimal netBefore = item.netQty().add(qty);
        BigDecimal net = item.getDoneAmount() == null ? amount(netBefore, item.getPrice())
                : item.getDoneAmount().subtract(Decimals.nz(item.getReturnAmount())).max(BigDecimal.ZERO);
        return portion(net, qty, netBefore);
    }

    /**
     * 订单关闭时本行的尾差调整：部分出入库的行（0 &lt; 已出入库数量 &lt; 订单数量）应得的金额减去已出入库金额；
     * 未出入库、已出完（含超发）的行没有尾差，返回 0。应得金额：
     * <ul>
     *     <li>没有生效过订单变更：round2(行金额 × 已出入库数量 / 订单数量)，行金额已扣除整单优惠的分摊；</li>
     *     <li>重新计价的行：冻结的已履约金额 + round2(变更后剩余金额 × 此后履约数量 / 变更后剩余数量)。</li>
     * </ul>
     * 部分退款另计在 returnAmount，仍可按原规则处理尾差。已全部退回的行不再调整。
     * 履约之后改价、还有没补回的退货时，doneAmount 已按加权成交额冲减，包含历史价差，不能用当前单价倒推；已全部补回的恢复了原金额，正常调整。
     * 首次履约之前改价的、旧价部分已全部退款的没有历史价差，与下单时定价的规则相同。
     *
     * @param item     订单行（关闭时加锁读取的最新值）
     * @param repriced 本行是否重新计价
     * @return 调整金额（订单币种），正数增加应收 / 应付，负数冲减
     */
    public static BigDecimal closeAdjust(ScmOrderItem item, boolean repriced) {
        return closeAdjust(item, repriced, false);
    }

    /** @param baseRefunded 重新计价之前的履约在下一批出入库之前已全部退款（{@link #baseRefunded}），成交余额中没有历史价差 */
    static BigDecimal closeAdjust(ScmOrderItem item, boolean repriced, boolean baseRefunded) {
        if (item.getAmount() == null || item.getQty() == null || item.getQty().signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (item.getDoneQty().compareTo(Decimals.nz(item.getReturnQty())) <= 0
                || (repriced && !pricedBeforeDelivery(item) && !baseRefunded && (unknownOpen(item) || Decimals.nz(item.getReplenishOpenQty()).signum() > 0))) {
            return BigDecimal.ZERO;
        }
        BigDecimal shipped = shippedQty(item);
        if (shipped.signum() <= 0 || shipped.compareTo(item.getQty()) >= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal expected;
        if (repriced && item.getPricingBaseQty() != null && item.getPricingBaseAmount() != null) {
            BigDecimal base = item.getPricingBaseAmount();
            BigDecimal fulfilled = shipped.subtract(item.getPricingBaseQty());
            BigDecimal open = item.getQty().subtract(item.getPricingBaseQty());
            if (open.signum() <= 0 || fulfilled.signum() <= 0) {
                return BigDecimal.ZERO;
            }
            expected = base.add(item.getAmount().subtract(base).multiply(fulfilled).divide(open, 2, RoundingMode.HALF_UP));
        } else if (repriced) {
            // 兼容只带变更标识的旧调用。只有四位单价的整个舍入区间落在同一分时才能确定未执行金额。
            BigDecimal open = item.getQty().subtract(shipped);
            BigDecimal value = open.multiply(item.getPrice());
            BigDecimal uncertainty = open.multiply(new BigDecimal("0.00005"));
            if (Decimals.money(value.add(uncertainty)).compareTo(Decimals.money(value.subtract(uncertainty))) != 0) {
                return BigDecimal.ZERO;
            }
            expected = item.getAmount().subtract(Decimals.money(value));
        } else {
            expected = item.getAmount().multiply(shipped).divide(item.getQty(), 2, RoundingMode.HALF_UP);
        }
        // 已退款部分不可通过关单追溯改价，成交余额最多减至零。
        return expected.max(Decimals.nz(item.getReturnAmount())).subtract(Decimals.nz(item.getDoneAmount()))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * 重新计价时已履约的部分是否都已退款：履约数量达到计价基准之后，在某次出入库之前手里已经没有任何货物（旧价、新价分开退或合在一起退），
     * 之后的成交余额只来自新价。
     * 还有待补回的不算，补回时会恢复原来含历史价差的金额。改价时已并入新价的待补回数量（没有计入基准数量）不再恢复，按清零处理
     *
     * @param postings 该行的出入库，按发生顺序
     */
    static boolean baseRefunded(ScmOrderItem item, List<TradePosting> postings) {
        if (item.getPricingBaseQty() == null || item.getPricingBaseQty().signum() <= 0) {
            return false;
        }
        BigDecimal fulfilled = BigDecimal.ZERO;
        BigDecimal held = BigDecimal.ZERO;
        BigDecimal open = BigDecimal.ZERO;
        Long baseDoc = item.getPricingBaseDocId();
        boolean before = baseDoc != null;
        for (TradePosting p : postings) {
            if (before && p.docId() > baseDoc) {
                before = false;
                open = item.getPricingBaseQty().subtract(fulfilled).max(BigDecimal.ZERO);
            }
            if (p.direction() > 0) {
                if (!before && held.signum() == 0 && open.signum() == 0 && fulfilled.compareTo(item.getPricingBaseQty()) >= 0) {
                    return true;
                }
                fulfilled = fulfilled.add(p.qty());
                held = held.add(p.qty());
                open = open.subtract(p.qty()).max(BigDecimal.ZERO);
            } else {
                held = held.subtract(p.qty());
                if (p.replenish() == 1) {
                    fulfilled = fulfilled.subtract(p.qty());
                    open = open.add(p.qty());
                }
            }
        }
        return false;
    }

    /** 最近一次重新计价时还没有履约 */
    private static boolean pricedBeforeDelivery(ScmOrderItem item) {
        return item.getPricingBaseQty() != null && item.getPricingBaseQty().signum() == 0 && Decimals.nz(item.getPricingBaseAmount()).signum() == 0;
    }

    /**
     * 本次出入库（非退货）消耗的整单优惠分摊额：剩余分摊额 × 本次数量 / 未完成数量，完成订单行的一批取剩余
     *
     * @param item 订单行，回写数量之后重新读取的值（同 {@link #outbound}）
     */
    public static BigDecimal outboundShare(ScmOrderItem item, BigDecimal qty) {
        Restored restored = unknownOpen(item) ? Restored.NONE : restored(item, qty);
        BigDecimal own = qty.subtract(restored.qty());
        boolean known = !unknownOpen(item);
        BigDecimal rest = Decimals.nz(item.getDiscountShare()).subtract(Decimals.nz(item.getDoneShare()))
                .subtract(known ? Decimals.nz(item.getReplenishOpenShare()) : BigDecimal.ZERO);
        BigDecimal remaining = openBefore(item, qty).subtract(known ? Decimals.nz(item.getReplenishOpenQty()) : BigDecimal.ZERO);
        if (own.signum() <= 0 || rest.signum() <= 0 || remaining.signum() <= 0) {
            return restored.share();
        }
        return restored.share().add(own.compareTo(remaining) >= 0 ? rest
                : rest.multiply(own).divide(remaining, 2, RoundingMode.HALF_UP).min(rest));
    }

    /** 补发的退货同时恢复合同可用的分摊优惠。退款已消耗的部分不能再次退还 */
    public static BigDecimal replenishShare(ScmOrderItem item, BigDecimal qty) {
        return returnShare(item, qty, BigDecimal.ZERO).negate();
    }

    /** 已回写退货数量。按尚可退的合同优惠和数量分配，最后一批取余 */
    public static BigDecimal returnShare(ScmOrderItem item, BigDecimal qty, BigDecimal amount) {
        if (item.getDoneQty() != null && item.getDoneShare() != null) {
            BigDecimal available = item.getDoneShare().subtract(Decimals.nz(item.getReturnShare())).max(BigDecimal.ZERO);
            return portion(available, qty, item.netQty().add(qty));
        }
        if (Decimals.nz(item.getDiscountShare()).signum() == 0) {
            return BigDecimal.ZERO;
        }
        return amount(qty, grossPrice(item)).subtract(amount).max(BigDecimal.ZERO);
    }

    /** 依次冲销可用余额。同一单内的拆行和分次退货都以剩余数量为分母 */
    static BigDecimal portion(BigDecimal balance, BigDecimal qty, BigDecimal remaining) {
        if (qty.signum() <= 0 || remaining.signum() <= 0 || balance.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        return qty.compareTo(remaining) >= 0 ? balance : balance.multiply(qty).divide(remaining, 2, RoundingMode.HALF_UP);
    }

    /** 一行的成交金额、优惠分摊以及对应单价。金额保留到分，不能由四舍五入后的单价反算 */
    public record Pricing(Long materialId, BigDecimal amount, BigDecimal discountShare, BigDecimal price, BigDecimal grossPrice) {

        Pricing inBase(BigDecimal rate) {
            if (rate.compareTo(BigDecimal.ONE) == 0) {
                return this;
            }
            return new Pricing(materialId, Decimals.money(amount.multiply(rate)), Decimals.money(discountShare.multiply(rate)),
                    price.multiply(rate).setScale(4, RoundingMode.HALF_UP), grossPrice.multiply(rate).setScale(4, RoundingMode.HALF_UP));
        }
    }

    /** 正式过账、草稿与预览共用。此时数量已更新，金额和分摊尚未更新 */
    static Pricing pricing(ScmOrderItem current, BigDecimal qty, boolean returns, boolean replenish) {
        BigDecimal value = returns ? returned(current, qty) : outbound(current, qty);
        BigDecimal share = !returns ? outboundShare(current, qty)
                : replenish ? replenishShare(current, qty).negate() : returnShare(current, qty, value);
        if (returns || unknownOpen(current) || Decimals.nz(current.getReplenishOpenQty()).signum() > 0) {
            return new Pricing(current.getMaterialId(), value, share, value.divide(qty, 4, RoundingMode.HALF_UP),
                    value.add(share).divide(qty, 4, RoundingMode.HALF_UP));
        }
        // 已回写本批数量，金额尚未回写，优惠前单价取本批开始时的余额。
        BigDecimal before = current.getQty().subtract(shippedQty(current)).add(qty);
        return new Pricing(current.getMaterialId(), value, share, current.getPrice(), grossPrice(current, before));
    }

    /** 依次推进草稿副本上的数量和金额，支持同一订单明细分批次、分库位录入多行 */
    static Pricing preview(ScmOrderItem state, BigDecimal requested, boolean returns, boolean replenish) {
        boolean entered = Decimals.nz(requested).signum() > 0;
        BigDecimal qty = entered ? requested : (returns ? state.netQty() : state.remainingQty());
        if (qty.signum() <= 0) {
            return new Pricing(state.getMaterialId(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        if (returns) {
            state.setReturnQty(state.getReturnQty().add(qty));
            if (replenish) {
                state.setReplenishQty(Decimals.nz(state.getReplenishQty()).add(qty));
            }
        } else {
            state.setDoneQty(state.getDoneQty().add(qty));
        }
        Pricing price = pricing(state, qty, returns, replenish);
        if (!entered) {
            return new Pricing(state.getMaterialId(), BigDecimal.ZERO, BigDecimal.ZERO, price.price(), price.grossPrice());
        }
        Restored open = openChange(state, qty, price, returns, replenish);
        if (open.qty().signum() != 0) {
            state.setReplenishOpenQty(Decimals.nz(state.getReplenishOpenQty()).add(open.qty()));
            boolean done = state.getReplenishOpenQty().signum() == 0;
            state.setReplenishOpenAmount(done ? BigDecimal.ZERO : state.getReplenishOpenAmount() == null ? null
                    : state.getReplenishOpenAmount().add(open.amount()));
            state.setReplenishOpenShare(done ? BigDecimal.ZERO : state.getReplenishOpenShare() == null ? null
                    : state.getReplenishOpenShare().add(open.share()));
        }
        if (returns && !replenish) {
            state.setReturnAmount(Decimals.nz(state.getReturnAmount()).add(price.amount()));
            state.setReturnShare(Decimals.nz(state.getReturnShare()).add(price.discountShare()));
        } else {
            state.setDoneAmount(Decimals.nz(state.getDoneAmount()).add(returns ? price.amount().negate() : price.amount()));
            state.setDoneShare(Decimals.nz(state.getDoneShare()).add(returns ? price.discountShare().negate() : price.discountShare()));
        }
        return price;
    }

    /**
     * 订单变更后的一行
     *
     * @param qty           变更后的数量
     * @param grossPrice    变更后的优惠前单价（没有整单优惠时即单价）
     * @param openQty       变更后未出入库的数量
     * @param doneAmount    已出入库金额
     * @param consumedShare 已出入库部分已分摊的整单优惠
     * @param keep          保持原金额、原分摊额不变（没有影响金额的变更，或已出完且没改的行）
     * @param keepAmount    keep 时的行金额
     * @param keepShare     keep 时的分摊额
     * @param openGross     未变更数量或单价时，沿用原行未履约的准确优惠前金额
     */
    public record ChangeLine(BigDecimal qty, BigDecimal grossPrice, BigDecimal openQty, BigDecimal doneAmount, BigDecimal consumedShare,
                             boolean keep, BigDecimal keepAmount, BigDecimal keepShare, BigDecimal openGross) {

        public ChangeLine(BigDecimal qty, BigDecimal grossPrice, BigDecimal openQty, BigDecimal doneAmount, BigDecimal consumedShare,
                          boolean keep, BigDecimal keepAmount, BigDecimal keepShare) {
            this(qty, grossPrice, openQty, doneAmount, consumedShare, keep, keepAmount, keepShare, null);
        }

        /** 新增的行 */
        public static ChangeLine added(BigDecimal qty, BigDecimal price) {
            return new ChangeLine(qty, price, qty, BigDecimal.ZERO, BigDecimal.ZERO, false, null, null);
        }

        /** 保持不变的行 */
        public static ChangeLine kept(BigDecimal amount, BigDecimal share) {
            return new ChangeLine(null, null, null, null, null, true, amount, Decimals.nz(share));
        }
    }

    /**
     * 变更后的行金额
     *
     * @param price 单价：未出入库部分的成交单价（4 位小数），keep 的行为 null（不变）
     */
    public record LineResult(BigDecimal amount, BigDecimal share, BigDecimal price) {
    }

    /**
     * 订单变更：已出入库的部分不变，未出入库部分 = 未出入库数量 × 优惠前单价，剩余的整单优惠（优惠 − 已出入库部分已分摊的 − 不变行的）
     * 按未出入库部分的金额比例分摊
     *
     * @param discount 变更后的整单优惠
     */
    public static List<LineResult> reallocate(List<ChangeLine> lines, BigDecimal discount) {
        BigDecimal off = Decimals.money(discount);
        if (off.signum() < 0) {
            throw new BizException("scm.error.wholeDiscountNegative");
        }
        BigDecimal fixed = BigDecimal.ZERO;
        List<BigDecimal> open = new ArrayList<>();
        for (ChangeLine l : lines) {
            if (l.keep()) {
                fixed = fixed.add(l.keepShare());
            } else {
                fixed = fixed.add(Decimals.nz(l.consumedShare()));
                // 单价和数量未改时直接保留准确的未履约总额，不能用四位显示单价乘回。
                open.add(l.openGross() != null ? l.openGross() : amount(l.openQty(), l.grossPrice()));
            }
        }
        BigDecimal pool = off.subtract(fixed);
        if (pool.signum() < 0) {
            throw new BizException("scm.error.wholeDiscountBelowDone", plain(fixed));
        }
        BigDecimal openTotal = Decimals.sum(open, a -> a);
        if (pool.compareTo(openTotal) > 0) {
            throw new BizException("scm.error.wholeDiscountExceedsOpen", plain(fixed.add(openTotal)));
        }
        List<BigDecimal> net = WholeDiscounts.allocate(open, pool);
        List<LineResult> result = new ArrayList<>(lines.size());
        int k = 0;
        for (ChangeLine l : lines) {
            if (l.keep()) {
                result.add(new LineResult(l.keepAmount(), l.keepShare(), null));
                continue;
            }
            BigDecimal gross = open.get(k);
            BigDecimal lineNet = net.get(k++);
            BigDecimal share = Decimals.nz(l.consumedShare()).add(gross.subtract(lineNet));
            BigDecimal amount = Decimals.nz(l.doneAmount()).add(lineNet);
            BigDecimal price = lineNet.compareTo(gross) == 0 || l.openQty().signum() == 0 ? l.grossPrice()
                    : lineNet.divide(l.openQty(), 4, RoundingMode.HALF_UP);
            result.add(new LineResult(amount, share, price));
        }
        return result;
    }

    /**
     * 已出入库部分已分摊的整单优惠（出入库时累计的 doneShare，不超过分摊额）；没有未完成数量时为全部分摊额
     *
     * @param item 变更前的订单行
     */
    public static BigDecimal consumedShare(ScmOrderItem item) {
        BigDecimal share = Decimals.nz(item.getDiscountShare());
        if (share.signum() == 0) {
            return BigDecimal.ZERO;
        }
        if (openQty(item, item.getQty()).signum() == 0) {
            return share;
        }
        BigDecimal done = Decimals.nz(item.getDoneShare());
        return done.signum() < 0 ? BigDecimal.ZERO : done.min(share);
    }

    /** 合同的未履约优惠前金额。退款不补发视为已履约，补发已在 doneAmount 和 doneShare 扣回 */
    static BigDecimal openGross(ScmOrderItem item) {
        return item.getAmount().subtract(Decimals.nz(item.getDoneAmount()))
                .add(Decimals.nz(item.getDiscountShare())).subtract(Decimals.nz(item.getDoneShare())).max(BigDecimal.ZERO);
    }

    /** 未履约部分的优惠前单价，待补回的数量按原金额恢复、不计入 */
    public static BigDecimal grossPrice(ScmOrderItem line) {
        ScmOrderItem item = settled(line);
        return grossPrice(item, item.getQty().subtract(Decimals.nz(item.getDoneQty())).add(Decimals.nz(item.getReplenishQty())));
    }

    private static BigDecimal grossPrice(ScmOrderItem item, BigDecimal open) {
        BigDecimal share = Decimals.nz(item.getDiscountShare());
        if (share.signum() == 0 || item.getQty().signum() == 0) {
            return item.getPrice();
        }
        if (open.signum() > 0) {
            return openGross(item).divide(open, 4, RoundingMode.HALF_UP);
        }
        return item.getAmount().add(share).divide(item.getQty(), 4, RoundingMode.HALF_UP);
    }

    /** 已出入库数量（已完成 − 需要补发的退货） */
    public static BigDecimal shippedQty(ScmOrderItem item) {
        BigDecimal shipped = item.getDoneQty().subtract(Decimals.nz(item.getReplenishQty()));
        return shipped.signum() < 0 ? BigDecimal.ZERO : shipped;
    }

    /** 变更后未出入库的数量 */
    public static BigDecimal openQty(ScmOrderItem item, BigDecimal newQty) {
        BigDecimal open = newQty.subtract(shippedQty(item));
        return open.signum() < 0 ? BigDecimal.ZERO : open;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
