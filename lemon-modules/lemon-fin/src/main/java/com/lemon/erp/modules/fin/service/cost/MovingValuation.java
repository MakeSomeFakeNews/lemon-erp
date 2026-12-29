package com.lemon.erp.modules.fin.service.cost;

import java.math.BigDecimal;
import java.time.LocalDate;

import static com.lemon.erp.modules.fin.service.cost.Valuation.money;
import static com.lemon.erp.modules.fin.service.cost.Valuation.unitOf;

/**
 * 移动加权平均：每次入库后重算平均单价，出库按当时的平均单价计价；结存数量为 0 时出库全部结存金额。
 * 结存为负（先出后入）时按最近的单价计价
 */
class MovingValuation implements Valuation {

    private BigDecimal qty;
    private BigDecimal amount;
    private BigDecimal lastUnit;
    private BigDecimal difference = BigDecimal.ZERO;
    /** 采购退货冲减到没有结存、仍有金额（正或负），或金额为负，之后的入库不承担这笔价差 */
    private boolean refunded;

    MovingValuation(BigDecimal openQty, BigDecimal openAmount, BigDecimal fallbackUnit) {
        this.qty = openQty;
        this.amount = openAmount;
        this.lastUnit = openQty.signum() > 0 ? unitOf(openAmount, openQty) : fallbackUnit;
    }

    @Override
    public void in(LocalDate date, BigDecimal q, BigDecimal a) {
        if (qty.signum() == 0) {
            settleRefund();
        }
        qty = qty.add(q);
        amount = amount.add(a);
        if (qty.signum() > 0) {
            settleRefund();
        }
        refreshUnit();
    }

    @Override
    public BigDecimal inAtCost(LocalDate date, BigDecimal q) {
        BigDecimal a = money(q.multiply(unit()));
        in(date, q, a);
        return a;
    }

    @Override
    public BigDecimal out(BigDecimal q) {
        BigDecimal cost;
        if (qty.signum() > 0 && q.compareTo(qty) >= 0) {
            // 全部出库：结存金额全部转出，超出部分按最近单价
            cost = amount.add(money(q.subtract(qty).multiply(lastUnit)));
        } else {
            cost = money(q.multiply(unit()));
        }
        qty = qty.subtract(q);
        amount = amount.subtract(cost);
        refreshUnit();
        return cost;
    }

    @Override
    public void returnOut(BigDecimal q, BigDecimal a) {
        boolean valued = amount.signum() >= 0;
        qty = qty.subtract(q);
        amount = amount.subtract(a);
        if (valued && qty.signum() > 0 && amount.signum() < 0) {
            // 高价批次已按平均单价耗用一部分，退货金额超过结存：结存不低于零，差额由出库成本承担
            difference = difference.add(amount);
            amount = BigDecimal.ZERO;
        } else if (valued && (amount.signum() < 0 || qty.signum() == 0 && amount.signum() > 0)) {
            refunded = true;
        }
        refreshUnit();
    }

    private void settleRefund() {
        if (refunded && (amount.signum() < 0 || qty.signum() == 0)) {
            difference = difference.add(amount);
            amount = BigDecimal.ZERO;
        }
        refunded = refunded && qty.signum() <= 0;
    }

    @Override
    public void adjust(BigDecimal a) {
        amount = amount.add(a);
        refreshUnit();
    }

    @Override
    public BigDecimal difference() {
        // 退货后没有结存、之后也没有入库的，剩余价差在期末转出
        return refunded && qty.signum() == 0 ? difference.add(amount) : difference;
    }

    @Override
    public void addDifference(BigDecimal a) {
        difference = difference.add(a);
    }

    @Override
    public BigDecimal closeAmount() {
        return amount;
    }

    @Override
    public BigDecimal unit() {
        return qty.signum() > 0 && amount.signum() >= 0 ? unitOf(amount, qty) : lastUnit;
    }

    private void refreshUnit() {
        if (qty.signum() > 0 && amount.signum() >= 0) {
            lastUnit = unitOf(amount, qty);
        }
    }
}
