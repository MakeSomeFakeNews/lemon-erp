package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 出库耗用的批次已采购退货时的重新计价：调整原出库的成本，领料已退回的部分按原比例调整退料入库的成本，
 * 这批退料又被耗用的继续调整耗用它的出库。原出库也可能改为耗用自己退回的批次，形成循环，
 * 所以把各笔退料的调整额作为未知数一次解出（退料调整 = 直接调整 + Σ 其他退料调整 × 传递比例），再统一舍入到分
 */
final class CostRevaluation {

    /** 传递比例构成的方程在这个精度内视为无解：退料全部被原领料自己耗用，没有出库可以承担 */
    private static final BigDecimal SINGULAR = new BigDecimal("1E-9");
    /** 比例、价差与循环耗用使用相同精度，兼顾 16 位整数金额、下方小数位及消元保护位。 */
    static final MathContext PRECISION = new MathContext(50, RoundingMode.HALF_EVEN);
    /**
     * 金额按分、数量最多 18 位。单次分摊偏离半分的最小非零差至少是 0.005 / 10^18 元。
     * 只消除比这个差值更小的计算尾差，避免把略低于半分的实际金额先舍到半分。
     */
    private static final int SETTLEMENT_SCALE = 22;
    /** 分担后又使其他工单低于零的，最多处理的轮数 */
    private static final int MAX_ROUNDS = 20;
    /** 不超过这个金额的差额是舍入误差 */
    private static final BigDecimal ROUNDING_LIMIT = new BigDecimal("0.05");

    /** 工单的领料余额 */
    interface WorkOrders {
        /** 尚未退回的领料成本，不能确定时为 0 */
        BigDecimal left(Long workOrderId);

        /** 领料已全部退回的工单上，含期初可冲减部分的剩余金额。没有退清的返回 0。 */
        BigDecimal clearedRemainder(Long workOrderId);
    }

    private final Map<CostEvent, Integer> order = new IdentityHashMap<>();
    private final List<CostEvent> events;
    private final Valuation valuation;
    private final ActualOut out;
    private final IssueReturns returns;
    private final Map<String, BigDecimal> otherIn;
    private final WorkOrders workOrders;

    CostRevaluation(List<CostEvent> events, Valuation valuation, ActualOut out, IssueReturns returns, Map<String, BigDecimal> otherIn,
                    WorkOrders workOrders) {
        this.events = events;
        this.valuation = valuation;
        this.out = out;
        this.returns = returns;
        this.otherIn = otherIn;
        this.workOrders = workOrders;
        for (int i = 0; i < events.size(); i++) {
            order.put(events.get(i), i);
        }
    }

    /** 调整后工单的领料成本、每笔退料都不低于零。有低于零的，该工单本期的各笔退料改按同一单价计价，与合并成一张单退料的结果一致 */
    void apply(List<Valuation.Revalued> first) {
        Map<Integer, BigDecimal> direct = new TreeMap<>();
        first.forEach(r -> direct.merge(order.get(r.row()), r.amount(), BigDecimal::add));
        Set<Long> touched = solve(direct, Map.of());
        for (int round = 0; round < MAX_ROUNDS && !touched.isEmpty(); round++) {
            Map<IssueReturns.Return, BigDecimal> impulses = new LinkedHashMap<>();
            for (Long woId : touched) {
                BigDecimal left = workOrders.left(woId);
                List<IssueReturns.Return> entries = returns.of(woId);
                if (left.signum() < 0 || entries.stream().anyMatch(e -> e.amount().signum() < 0)) {
                    impulses.putAll(level(entries, left.min(BigDecimal.ZERO)));
                }
            }
            touched = impulses.isEmpty() ? Set.of() : solve(Map.of(), impulses);
        }
    }

    /**
     * 各笔退料改按同一单价计价
     *
     * @param change 退料合计应调整的金额（负数），合计最多减到零
     * @return 各笔退料的调整额
     */
    private static Map<IssueReturns.Return, BigDecimal> level(List<IssueReturns.Return> entries, BigDecimal change) {
        BigDecimal total = Decimals.sum(entries, IssueReturns.Return::amount).add(change).max(BigDecimal.ZERO);
        BigDecimal qty = Decimals.sum(entries, IssueReturns.Return::qty);
        if (qty.signum() <= 0) {
            return Map.of();
        }
        Map<IssueReturns.Return, BigDecimal> result = distribute(entries, total, qty, false);
        return result.values().stream().anyMatch(d -> d.signum() != 0) ? result : Map.of();
    }

    /** 按累计数量分摊。循环耗用的求解结果可能是循环小数，不能先舍入工单总额或单笔金额。 */
    private static Map<IssueReturns.Return, BigDecimal> distribute(List<IssueReturns.Return> entries, BigDecimal total,
                                                                  BigDecimal qty, boolean book) {
        Map<IssueReturns.Return, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal done = BigDecimal.ZERO;
        BigDecimal given = BigDecimal.ZERO;
        for (IssueReturns.Return e : entries) {
            done = done.add(e.qty());
            BigDecimal upTo = total.multiply(done).divide(qty, PRECISION);
            if (book) {
                upTo = bookedMoney(upTo);
            }
            BigDecimal delta = upTo.subtract(given).subtract(e.amount());
            // 本次直接调整为零的批次也要参与后续传回的价差分摊。
            result.put(e, delta);
            given = upTo;
        }
        return result;
    }

    /** 仅在最终入账时消除循环小数在半分边界上的计算尾差。 */
    private static BigDecimal bookedMoney(BigDecimal amount) {
        return Valuation.money(amount.setScale(SETTLEMENT_SCALE, Decimals.ROUNDING));
    }

    /**
     * @param direct   出库行 → 直接调整的成本
     * @param impulses 退料 → 直接调整的入库成本
     * @return 领料成本有变化的工单
     */
    private Set<Long> solve(Map<Integer, BigDecimal> direct, Map<IssueReturns.Return, BigDecimal> impulses) {
        // 受影响的退料
        Map<IssueReturns.Return, Integer> index = new LinkedHashMap<>();
        Map<Long, BigDecimal> leveledQty = new LinkedHashMap<>();
        impulses.keySet().forEach(e -> {
            index.putIfAbsent(e, index.size());
            leveledQty.merge(e.row().issueWoId(), e.qty(), BigDecimal::add);
        });
        direct.keySet().forEach(r -> returns.shares(events.get(r)).keySet().forEach(e -> index.putIfAbsent(e, index.size())));
        List<IssueReturns.Return> entries = new ArrayList<>(index.keySet());
        List<List<Valuation.Use>> uses = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            List<Valuation.Use> used = valuation.uses(entries.get(i));
            uses.add(used);
            for (Valuation.Use u : used) {
                for (IssueReturns.Return e : returns.shares(u.row()).keySet()) {
                    if (index.putIfAbsent(e, index.size()) == null) {
                        entries.add(e);
                    }
                }
            }
        }
        int n = entries.size();
        BigDecimal[][] a = new BigDecimal[n][n + 1];
        for (BigDecimal[] row : a) {
            Arrays.fill(row, BigDecimal.ZERO);
        }
        for (int i = 0; i < n; i++) {
            a[i][i] = a[i][i].add(BigDecimal.ONE);
            a[i][n] = a[i][n].add(impulses.getOrDefault(entries.get(i), BigDecimal.ZERO));
            for (Valuation.Use u : uses.get(i)) {
                Map<IssueReturns.Return, BigDecimal> shares = returns.shares(u.row());
                if (shares.isEmpty()) {
                    continue;
                }
                BigDecimal ratio = u.qty().divide(entries.get(i).qty(), PRECISION);
                Long woId = u.row().issueWoId();
                BigDecimal qty = leveledQty.get(woId);
                if (qty != null) {
                    // 负额重分时，退料被原工单耗用而传回的价差也按同一单价分摊。
                    // 保留原领料已退回的总比例，避免按旧比例把价差重新集中到末批。
                    BigDecimal returned = Decimals.sum(shares.values());
                    // 传回的价差 = 重估后批次金额 × 耗用比例 − 实际已记账金额。上次耗用已舍入到分。
                    BigDecimal offset = entries.get(i).amount().multiply(ratio, PRECISION).subtract(u.booked());
                    for (IssueReturns.Return e : returns.of(woId)) {
                        BigDecimal share = returned.multiply(e.qty()).divide(qty, PRECISION);
                        BigDecimal[] row = a[index.get(e)];
                        row[i] = row[i].subtract(ratio.multiply(share, PRECISION));
                        row[n] = row[n].add(offset.multiply(share, PRECISION));
                    }
                } else {
                    for (Map.Entry<IssueReturns.Return, BigDecimal> s : shares.entrySet()) {
                        BigDecimal[] row = a[index.get(s.getKey())];
                        row[i] = row[i].subtract(ratio.multiply(s.getValue(), PRECISION));
                    }
                }
            }
        }
        direct.forEach((r, amount) -> returns.shares(events.get(r)).forEach((e, share) -> {
            BigDecimal[] row = a[index.get(e)];
            row[n] = row[n].add(amount.multiply(share));
        }));
        BigDecimal[] y = eliminate(a, n);

        // 同价重分时，工单各批使用同一份未舍入的求解总额。
        Map<IssueReturns.Return, BigDecimal> allocated = new LinkedHashMap<>();
        leveledQty.forEach((woId, qty) -> {
            List<IssueReturns.Return> batches = returns.of(woId);
            BigDecimal total = Decimals.sum(batches, e -> e.amount().add(y[index.get(e)]));
            allocated.putAll(distribute(batches, total, qty, true));
        });
        Map<Integer, BigDecimal> rows = new TreeMap<>(direct);
        for (int i = 0; i < n; i++) {
            IssueReturns.Return entry = entries.get(i);
            BigDecimal before = entry.amount();
            BigDecimal amount = allocated.get(entry);
            if (amount == null) {
                amount = bookedMoney(y[i]);
            }
            entry.adjust(amount);
            // 同一批可能多次重估，按各次耗用实际记账的金额取差，避免每次对价差单独舍入。
            BigDecimal left = amount;
            for (Valuation.Use u : uses.get(i)) {
                BigDecimal delta = u.revalue(entry);
                rows.merge(order.get(u.row()), delta, BigDecimal::add);
                left = left.subtract(delta);
            }
            // 退料的入库成本增加，工单的净领料减少
            out.add(entry.row(), BigDecimal.ZERO, amount.negate());
            valuation.adjustLayers(entry, before, left);
        }
        Set<Long> touched = new TreeSet<>();
        Map<Long, CostEvent> issues = new TreeMap<>();
        CostEvent bearer = null;
        BigDecimal largest = BigDecimal.ZERO;
        for (Map.Entry<Integer, BigDecimal> e : rows.entrySet()) {
            CostEvent row = events.get(e.getKey());
            BigDecimal amount = e.getValue();
            adjust(row, amount);
            if (row.issueWoId() != null && !CostCalculator.isOtherIn(row)) {
                touched.add(row.issueWoId());
                issues.put(row.issueWoId(), row);
            } else if (amount.abs().compareTo(largest) > 0) {
                bearer = row;
                largest = amount.abs();
            }
        }
        // 已全部退回的工单没有剩余投入
        BigDecimal rest = BigDecimal.ZERO;
        for (Map.Entry<Long, CostEvent> e : issues.entrySet()) {
            BigDecimal left = workOrders.clearedRemainder(e.getKey());
            if (left.signum() != 0) {
                adjust(e.getValue(), left.negate());
                if (left.abs().compareTo(ROUNDING_LIMIT) <= 0) {
                    for (IssueReturns.Return entry : entries) {
                        if (e.getKey().equals(entry.row().issueWoId())) {
                            left = valuation.absorbRounding(entry, left);
                            if (left.signum() == 0) {
                                break;
                            }
                        }
                    }
                }
                rest = rest.add(left);
            }
        }
        // 舍入误差由金额最大的其他出库承担；没有出库可以承担的单列差额
        if (bearer != null && rest.abs().compareTo(ROUNDING_LIMIT) <= 0) {
            adjust(bearer, rest);
        } else {
            valuation.addDifference(rest);
        }
        return touched;
    }

    private void adjust(CostEvent row, BigDecimal amount) {
        if (CostCalculator.isOtherIn(row)) {
            otherIn.merge(row.ioCategory(), amount.negate(), BigDecimal::add);
        } else {
            out.add(row, BigDecimal.ZERO, amount);
        }
    }

    /** 高斯-约当消元，a 的最后一列为常数项。没有唯一解的未知数取 0 */
    private static BigDecimal[] eliminate(BigDecimal[][] a, int n) {
        int[] pivotOf = new int[n];
        int row = 0;
        for (int col = 0; col < n; col++) {
            pivotOf[col] = -1;
            int best = row;
            for (int i = row; i < n; i++) {
                if (a[i][col].abs().compareTo(a[best][col].abs()) > 0) {
                    best = i;
                }
            }
            if (row >= n || a[best][col].abs().compareTo(SINGULAR) < 0) {
                continue;
            }
            BigDecimal[] p = a[best];
            a[best] = a[row];
            a[row] = p;
            for (int i = 0; i < n; i++) {
                if (i == row || a[i][col].signum() == 0) {
                    continue;
                }
                BigDecimal factor = a[i][col].divide(p[col], PRECISION);
                a[i][col] = BigDecimal.ZERO;
                for (int j = col + 1; j <= n; j++) {
                    if (p[j].signum() != 0) {
                        a[i][j] = a[i][j].subtract(factor.multiply(p[j], PRECISION), PRECISION);
                    }
                }
            }
            pivotOf[col] = row++;
        }
        BigDecimal[] y = new BigDecimal[n];
        for (int col = 0; col < n; col++) {
            y[col] = pivotOf[col] < 0 ? BigDecimal.ZERO : a[pivotOf[col]][n].divide(a[pivotOf[col]][col], PRECISION);
        }
        return y;
    }
}
