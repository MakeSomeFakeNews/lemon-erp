package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 成本核算中按发生顺序逐笔计价的存货（移动加权平均、先进先出），金额保留 2 位小数
 */
interface Valuation {

    /** 成本单价的小数位（比单据单价多保留 2 位，减少按单价计价的尾差） */
    int UNIT_SCALE = 6;

    /** 按给定金额入库（采购入库、完工入库） */
    void in(LocalDate date, BigDecimal qty, BigDecimal amount);

    /**
     * 完工入库、采购入库等，记录来源工单
     *
     * @param woId 完工入库的工单，其他来源为 0
     */
    default void in(LocalDate date, BigDecimal qty, BigDecimal amount, Long woId) {
        in(date, qty, amount);
    }

    /** 按当前成本入库（其他入库、退料、销售退货），返回入库金额 */
    BigDecimal inAtCost(LocalDate date, BigDecimal qty);

    /** 出库，返回出库成本 */
    BigDecimal out(BigDecimal qty);

    /** 采购入库，记录来源的采购订单和订单行 */
    default void purchase(LocalDate date, BigDecimal qty, BigDecimal amount, Long orderId, Long orderItemId) {
        in(date, qty, amount);
    }

    /**
     * 生产退料入库，记录来源
     *
     * @param source 退料的标识，供 {@link #adjustLayers} 调整这批退料的成本
     */
    default void in(LocalDate date, BigDecimal qty, BigDecimal amount, IssueReturns.Return source) {
        in(date, qty, amount);
    }

    /** 一笔出库耗用退料批次的数量区间。方程按比例求解，实际金额按区间两端的累计金额之差计算。 */
    final class Use {
        private final CostEvent row;
        private final BigDecimal from;
        private final BigDecimal to;
        private BigDecimal booked;

        Use(CostEvent row, BigDecimal from, BigDecimal to, BigDecimal booked) {
            this.row = row;
            this.from = from;
            this.to = to;
            this.booked = booked;
        }

        CostEvent row() {
            return row;
        }

        BigDecimal qty() {
            return to.subtract(from);
        }

        BigDecimal booked() {
            return booked;
        }

        /** 按本次重估后的总量和总额重新分摊，与上一次实际记账金额比较。 */
        BigDecimal revalue(IssueReturns.Return batch) {
            BigDecimal next = cumulative(batch.amount(), to, batch.qty()).subtract(cumulative(batch.amount(), from, batch.qty()));
            BigDecimal delta = next.subtract(booked);
            booked = next;
            return delta;
        }

        static BigDecimal cumulative(BigDecimal amount, BigDecimal qty, BigDecimal total) {
            return amount.multiply(qty).divide(total, Decimals.MONEY_SCALE, Decimals.ROUNDING);
        }
    }

    /** 本期耗用了这笔退料的出库，以及耗用数量占退料的比例 */
    default List<Use> uses(IssueReturns.Return source) {
        return List.of();
    }

    /**
     * 一笔退料入库重新计价后，调整仍在库的部分。补欠数、抵作采购退货等不能对应到出库的部分计入差额。
     *
     * @param before 这批退料重估前的总成本
     * @param left   重估差额扣除已分摊到各笔出库的部分
     */
    default void adjustLayers(IssueReturns.Return source, BigDecimal before, BigDecimal left) {
    }

    /** 循环耗用时，仍在库的退料批次优先承担该工单的舍入尾差，返回没有分摊的金额。 */
    default BigDecimal absorbRounding(IssueReturns.Return source, BigDecimal amount) {
        return amount;
    }

    /** 增加不能对应到出库的差额 */
    void addDifference(BigDecimal amount);

    /** 采购退货：按退货的不含税金额冲减 */
    void returnOut(BigDecimal qty, BigDecimal amount);

    /** 出库，记录耗用的出入库行：之后原入库批次被采购退货时，据此调整它的成本 */
    default BigDecimal out(BigDecimal qty, CostEvent row) {
        return out(qty);
    }

    /**
     * 采购退货，优先冲减同一订单行入库的批次
     *
     * @return 退回的批次已被本期出库耗用的，这些出库改按实际留下的批次计价的差额
     */
    default List<Revalued> returnOut(BigDecimal qty, BigDecimal amount, Long orderId, Long orderItemId) {
        returnOut(qty, amount);
        return List.of();
    }

    /** 出库成本的调整，负数为调减 */
    record Revalued(CostEvent row, BigDecimal amount) {
    }

    /** 退货金额与冲减的结存成本之差中，不能对应到本期某笔出库的部分（以前期间已耗用等），应计入出库成本，负数为冲减 */
    BigDecimal difference();

    /** 调整结存金额（尾差） */
    void adjust(BigDecimal amount);

    /** 期末结存金额 */
    BigDecimal closeAmount();

    /** 当前单价：下一笔出库的计价单价 */
    BigDecimal unit();

    static BigDecimal money(BigDecimal v) {
        return v.setScale(Decimals.MONEY_SCALE, Decimals.ROUNDING);
    }

    static BigDecimal unitOf(BigDecimal amount, BigDecimal qty) {
        return amount.divide(qty, UNIT_SCALE, Decimals.ROUNDING);
    }
}
