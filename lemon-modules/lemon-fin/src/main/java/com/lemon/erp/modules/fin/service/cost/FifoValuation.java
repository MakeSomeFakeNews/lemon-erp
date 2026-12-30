package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.lemon.erp.modules.fin.service.cost.Valuation.money;
import static com.lemon.erp.modules.fin.service.cost.Valuation.unitOf;

/**
 * 先进先出：每次入库形成一个批次，出库先消耗最早的批次；采购退货冲减原订单行的批次，已被耗用的由现有批次代替，差额调整耗用它的出库成本。
 * 批次不够出库时（先出后入），不足部分按最近的单价计价并记为欠数，之后的入库先补欠数
 */
class FifoValuation implements Valuation {

    /** 结存批次（数量可为负，表示期末欠数） */
    static final class Layer {
        final LocalDate date;
        BigDecimal qty;
        BigDecimal amount;
        /** 来源的完工工单，0 为其他来源，空为升级前结转、没有记录来源 */
        final Long woId;
        /** 来源的采购订单、订单行 */
        final Long orderId;
        final Long orderItemId;
        /** 本期生产退料形成的批次对应的退料，不结转到下期 */
        IssueReturns.Return source;

        Layer(LocalDate date, BigDecimal qty, BigDecimal amount, Long woId) {
            this(date, qty, amount, woId, null, null);
        }

        Layer(LocalDate date, BigDecimal qty, BigDecimal amount, Long woId, Long orderId, Long orderItemId) {
            this.woId = woId;
            this.orderId = orderId;
            this.orderItemId = orderItemId;
            this.date = date;
            this.qty = qty;
            this.amount = amount;
        }
    }

    /** 本期出库耗用的某订单行入库的数量 */
    private static final class Consumed {
        private final CostEvent row;
        private BigDecimal qty;

        Consumed(CostEvent row, BigDecimal qty) {
            this.row = row;
            this.qty = qty;
        }
    }

    private final Deque<Layer> layers = new ArrayDeque<>();
    /** 订单行 ID → 耗用它的出库 */
    private final Map<Long, Deque<Consumed>> consumed = new HashMap<>();
    /** 退料入库 → 各次出库耗用的数量区间，补欠数和直接冲抵采购退货的数量不计入出库 */
    private final Map<IssueReturns.Return, List<Use>> returnUses = new HashMap<>();
    private BigDecimal difference = BigDecimal.ZERO;
    private BigDecimal shortQty = BigDecimal.ZERO;
    private BigDecimal shortAmount = BigDecimal.ZERO;
    private LocalDate shortDate;
    private LocalDate lastDate;
    private BigDecimal lastUnit;

    FifoValuation(List<Layer> opening, BigDecimal fallbackUnit) {
        this.lastUnit = fallbackUnit;
        for (Layer l : opening) {
            if (l.qty.signum() > 0) {
                layers.add(new Layer(l.date, l.qty, l.amount, l.woId, l.orderId, l.orderItemId));
                lastUnit = unitOf(l.amount, l.qty);
                lastDate = l.date;
            } else if (l.qty.signum() < 0) {
                shortQty = shortQty.subtract(l.qty);
                shortAmount = shortAmount.subtract(l.amount);
                shortDate = l.date;
            }
        }
    }

    @Override
    public void in(LocalDate date, BigDecimal q, BigDecimal a) {
        in(date, q, a, 0L);
    }

    @Override
    public void in(LocalDate date, BigDecimal q, BigDecimal a, Long woId) {
        in(date, q, a, woId, null, null, null);
    }

    @Override
    public void purchase(LocalDate date, BigDecimal q, BigDecimal a, Long orderId, Long orderItemId) {
        in(date, q, a, 0L, orderId, orderItemId, null);
    }

    @Override
    public void in(LocalDate date, BigDecimal q, BigDecimal a, IssueReturns.Return source) {
        in(date, q, a, 0L, null, null, source);
    }

    @Override
    public List<Use> uses(IssueReturns.Return source) {
        return returnUses.getOrDefault(source, List.of());
    }

    @Override
    public void adjustLayers(IssueReturns.Return source, BigDecimal before, BigDecimal left) {
        for (Layer l : layers) {
            if (l.source == source) {
                // 结存取批次总额扣除累计耗用，不单独舍入。工单内重新分摊前可能短暂为负，库存最低为零。
                BigDecimal part = left;
                if (source.qty().compareTo(l.qty.add(Decimals.sum(uses(source), Use::qty))) != 0
                        || before.signum() < 0 || source.amount().signum() < 0) {
                    // 补欠数或抵作其他采购退货的数量没有对应的出库，单列它们承担的差额。
                    BigDecimal after = remaining(l, source.amount()).max(BigDecimal.ZERO);
                    part = after.subtract(remaining(l, before).max(BigDecimal.ZERO));
                }
                BigDecimal applied = part.max(l.amount.max(BigDecimal.ZERO).negate());
                l.amount = l.amount.add(applied);
                left = left.subtract(applied);
                break;
            }
        }
        difference = difference.add(left);
    }

    private static BigDecimal remaining(Layer layer, BigDecimal amount) {
        BigDecimal total = layer.source.qty();
        return amount.subtract(Use.cumulative(amount, total.subtract(layer.qty), total));
    }

    @Override
    public BigDecimal absorbRounding(IssueReturns.Return source, BigDecimal amount) {
        for (Layer layer : layers) {
            if (layer.source == source) {
                BigDecimal applied = amount.max(layer.amount.max(BigDecimal.ZERO).negate());
                layer.amount = layer.amount.add(applied);
                // 入库总额也包含库存承担的尾差，否则下次抵销、重估时会把这笔钱当成无来源的价差。
                source.adjust(applied);
                return amount.subtract(applied);
            }
        }
        return amount;
    }

    @Override
    public void addDifference(BigDecimal a) {
        difference = difference.add(a);
    }

    private void in(LocalDate date, BigDecimal q, BigDecimal a, Long woId, Long orderId, Long orderItemId, IssueReturns.Return source) {
        if (q.signum() <= 0) {
            return;
        }
        lastUnit = unitOf(a, q);
        lastDate = date;
        if (shortQty.signum() > 0) {
            // 先补欠数：欠数按出库时的单价已计入出库成本，补上后欠数清零，差额由本期出库成本承担
            BigDecimal fill = q.min(shortQty);
            BigDecimal fillAmount = fill.compareTo(q) == 0 ? a : money(a.multiply(fill).divide(q, 10, RoundingMode.HALF_UP));
            BigDecimal shortPart = fill.compareTo(shortQty) == 0 ? shortAmount
                    : money(shortAmount.multiply(fill).divide(shortQty, 10, RoundingMode.HALF_UP));
            shortQty = shortQty.subtract(fill);
            shortAmount = shortAmount.subtract(shortPart);
            q = q.subtract(fill);
            a = a.subtract(fillAmount);
            if (q.signum() == 0) {
                return;
            }
        }
        Layer layer = new Layer(date, q, a, woId, orderId, orderItemId);
        layer.source = source;
        layers.addLast(layer);
    }

    @Override
    public BigDecimal inAtCost(LocalDate date, BigDecimal q) {
        BigDecimal a = money(q.multiply(unit()));
        in(date, q, a);
        return a;
    }

    @Override
    public BigDecimal out(BigDecimal q) {
        return out(q, null);
    }

    @Override
    public BigDecimal out(BigDecimal q, CostEvent row) {
        BigDecimal cost = BigDecimal.ZERO;
        while (q.signum() > 0 && !layers.isEmpty()) {
            Layer head = layers.peekFirst();
            lastUnit = unitOf(head.amount, head.qty);
            BigDecimal part = head.qty.min(q);
            cost = cost.add(take(head, part, row));
            q = q.subtract(part);
        }
        if (q.signum() > 0) {
            BigDecimal part = money(q.multiply(lastUnit));
            cost = cost.add(part);
            shortDate = shortDate != null ? shortDate : lastDate;
            shortQty = shortQty.add(q);
            shortAmount = shortAmount.add(part);
        }
        return cost;
    }

    @Override
    public void returnOut(BigDecimal q, BigDecimal a) {
        List<Layer> order = new ArrayList<>(layers);
        Collections.reverse(order);
        order.sort(Comparator.comparing(l -> l.woId != null && l.woId != 0L));
        BigDecimal known = Decimals.sum(order, l -> l.qty).min(q);
        Portion left = new Portion(q, a);
        if (known.signum() > 0) {
            Portion part = left.split(known);
            reduce(order, part.qty, part.amount);
        }
        if (left.qty.signum() > 0) {
            shortQty = shortQty.add(left.qty);
            shortAmount = shortAmount.add(left.amount);
        }
    }

    /**
     * 依次冲减：同一订单行的批次；没有记录订单行、金额足够的批次（升级前结转、退料入库等，单价最接近的优先）。
     * 仍不足的，退回的货物已经被出库耗用，等于那些出库实际用的是现在留下的批次：从最早的批次起按其成本冲减（自产完工的最后），
     * 与退货金额的差额调整原出库的成本，结存成本不会为负
     */
    @Override
    public List<Revalued> returnOut(BigDecimal q, BigDecimal a, Long orderId, Long orderItemId) {
        if (orderItemId == null) {
            returnOut(q, a);
            return List.of();
        }
        BigDecimal unit = unitOf(a, q);
        List<Layer> own = new ArrayList<>(layers.stream().filter(l -> orderItemId.equals(l.orderItemId)).toList());
        Collections.reverse(own);
        List<Layer> unknown = new ArrayList<>(layers.stream().filter(l -> l.orderItemId == null && (l.woId == null || l.woId == 0L)
                && (l.orderId == null || l.orderId.equals(orderId))).toList());
        Collections.reverse(unknown);
        unknown.sort(Comparator.comparing((Layer l) -> !Objects.equals(l.orderId, orderId))
                .thenComparing(l -> unitOf(l.amount, l.qty).subtract(unit).abs()));
        Portion left = new Portion(q, a);
        BigDecimal ownQty = Decimals.sum(own, l -> l.qty).min(q);
        if (ownQty.signum() > 0) {
            Portion part = left.split(ownQty);
            reduce(own, part.qty, part.amount);
        }
        // 本期生产退料的批次是混合成本，先找确知耗用了这批货物的领料重新计价，没有时才由它代替
        reduceSufficient(unknown.stream().filter(l -> l.source == null).toList(), left);
        List<Revalued> revalued = new ArrayList<>();
        Deque<Consumed> used = consumed.getOrDefault(orderItemId, new ArrayDeque<>());
        while (left.qty.signum() > 0 && !used.isEmpty()) {
            Consumed c = used.peekLast();
            Portion part = left.split(c.qty.min(left.qty));
            c.qty = c.qty.subtract(part.qty);
            if (c.qty.signum() == 0) {
                used.pollLast();
            }
            BigDecimal delta = replace(part, c.row);
            // 金额碰巧相同也可能抵掉了部分退料数量，须按剩余数量重新分摊。
            revalued.add(new Revalued(c.row, delta));
        }
        reduceSufficient(unknown.stream().filter(l -> l.source != null).toList(), left);
        if (left.qty.signum() > 0) {
            difference = difference.add(replace(left, null));
        }
        return revalued;
    }

    /** 金额足够的批次，按退货金额冲减 */
    private void reduceSufficient(List<Layer> from, Portion left) {
        for (Layer l : from) {
            BigDecimal take = l.qty.min(left.qty);
            if (take.signum() > 0 && left.amountOf(take).compareTo(l.amount) <= 0) {
                Portion part = left.split(take);
                reduce(List.of(l), part.qty, part.amount);
            }
        }
    }

    /** 尚未冲减的退货数量和金额 */
    private static final class Portion {
        private BigDecimal qty;
        private BigDecimal amount;

        Portion(BigDecimal qty, BigDecimal amount) {
            this.qty = qty;
            this.amount = amount;
        }

        BigDecimal amountOf(BigDecimal q) {
            return q.compareTo(qty) >= 0 ? amount : money(amount.multiply(q).divide(qty, 10, RoundingMode.HALF_UP));
        }

        Portion split(BigDecimal q) {
            Portion part = new Portion(q, amountOf(q));
            qty = qty.subtract(part.qty);
            amount = amount.subtract(part.amount);
            return part;
        }
    }

    /** 从来源批次按退货金额冲减。冲完的批次剩下的差额（运费、尾差）留在下一批，不足的部分计入差额 */
    private void reduce(List<Layer> from, BigDecimal q, BigDecimal a) {
        Portion left = new Portion(q, a);
        BigDecimal rest = BigDecimal.ZERO;
        for (Layer l : from) {
            if (left.qty.signum() <= 0) {
                break;
            }
            Portion part = left.split(l.qty.min(left.qty));
            l.qty = l.qty.subtract(part.qty);
            l.amount = l.amount.subtract(part.amount).add(rest);
            rest = BigDecimal.ZERO;
            if (l.qty.signum() == 0) {
                layers.remove(l);
                rest = l.amount;
            } else if (l.amount.signum() < 0) {
                rest = l.amount;
                l.amount = BigDecimal.ZERO;
            }
        }
        if (rest.signum() == 0) {
            return;
        }
        for (Layer l : replacements()) {
            BigDecimal part = rest.max(l.amount.max(BigDecimal.ZERO).negate());
            l.amount = l.amount.add(part);
            rest = rest.subtract(part);
            if (rest.signum() == 0) {
                return;
            }
        }
        // 剩下的正数差额没有结存可以承担，随本期出库成本转出
        difference = difference.add(rest.min(BigDecimal.ZERO));
    }

    /** 可以代替已耗用批次的结存，按先进先出，自产完工的最后 */
    private List<Layer> replacements() {
        return layers.stream().sorted(Comparator.comparing(l -> l.woId != null && l.woId != 0L)).toList();
    }

    /**
     * 退回的货物已被 row 耗用：改为耗用现有批次，返回其成本的变化
     *
     * @param row 为空时不能确定是哪笔出库
     */
    private BigDecimal replace(Portion left, CostEvent row) {
        BigDecimal delta = BigDecimal.ZERO;
        for (Layer l : replacements()) {
            if (left.qty.signum() <= 0) {
                break;
            }
            Portion part = left.split(l.qty.min(left.qty));
            BigDecimal cost = take(l, part.qty, row);
            delta = delta.add(cost.subtract(part.amount));
        }
        if (left.qty.signum() > 0) {
            shortDate = shortDate != null ? shortDate : lastDate;
            shortQty = shortQty.add(left.qty);
            shortAmount = shortAmount.add(left.amount);
        }
        return delta;
    }

    /** 从一个批次出库，返回成本 */
    private BigDecimal take(Layer l, BigDecimal q, CostEvent row) {
        BigDecimal cost = l.qty.compareTo(q) <= 0 ? l.amount : money(l.amount.multiply(q).divide(l.qty, 10, RoundingMode.HALF_UP));
        if (l.source != null) {
            BigDecimal total = l.source.qty();
            BigDecimal from = total.subtract(l.qty);
            BigDecimal to = from.add(q);
            // 退料分次领用与重估采用同一套累计金额。若批次另有采购退货价差，仍按其实际余额出库。
            if (l.amount.compareTo(remaining(l, l.source.amount())) == 0) {
                cost = Use.cumulative(l.source.amount(), to, total).subtract(Use.cumulative(l.source.amount(), from, total));
            }
            if (row != null && l.source.fullyReturns(row)) {
                // 原领料改用自己全退的这批料，只冲减批次，不能把它当成另一次实际领用参与分摊。
                l.source.offset(q, cost);
            } else if (row != null) {
                returnUses.computeIfAbsent(l.source, k -> new ArrayList<>()).add(new Use(row, from, to, cost));
            }
        } else if (l.orderItemId != null && row != null) {
            consumed.computeIfAbsent(l.orderItemId, k -> new ArrayDeque<>()).addLast(new Consumed(row, q));
        }
        l.qty = l.qty.subtract(q);
        l.amount = l.amount.subtract(cost);
        if (l.qty.signum() == 0) {
            layers.remove(l);
        }
        return cost;
    }

    @Override
    public BigDecimal difference() {
        return difference;
    }

    @Override
    public void adjust(BigDecimal a) {
        if (!layers.isEmpty()) {
            layers.peekLast().amount = layers.peekLast().amount.add(a);
        }
    }

    @Override
    public BigDecimal closeAmount() {
        return Decimals.sum(layers, l -> l.amount).subtract(shortAmount);
    }

    @Override
    public BigDecimal unit() {
        Layer head = layers.peekFirst();
        return head != null ? unitOf(head.amount, head.qty) : lastUnit;
    }

    /** 期末结存批次，欠数为一个数量为负的批次 */
    List<Layer> closingLayers() {
        List<Layer> list = new ArrayList<>(layers);
        if (shortQty.signum() > 0) {
            list.add(new Layer(shortDate != null ? shortDate : lastDate != null ? lastDate : LocalDate.now(),
                    shortQty.negate(), shortAmount.negate(), 0L));
        }
        return list;
    }
}
