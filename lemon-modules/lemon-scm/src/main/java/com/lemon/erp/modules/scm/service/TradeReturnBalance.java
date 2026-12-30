package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.scm.dto.TradePosting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.scm.service.OrderLineAmounts.portion;

/**
 * 每个订单行的实际可退余额。订单上的履约金额用于补收、补发和变更，本单手工优惠等调整只反映在正式单据上。
 * 原币、本位币及各项优惠独立冲销，不能从另一币种的舍入结果重新折算。
 */
final class TradeReturnBalance {

    private BigDecimal qty = BigDecimal.ZERO;
    private BigDecimal amount;
    private BigDecimal amountFc;
    private BigDecimal share = BigDecimal.ZERO;
    private BigDecimal shareFc = BigDecimal.ZERO;
    private BigDecimal lineDiscount = BigDecimal.ZERO;
    private BigDecimal lineDiscountFc = BigDecimal.ZERO;
    private boolean manualDiscount;
    private BigDecimal tax;
    private final BigDecimal rate;
    private boolean sameRate = true;
    private boolean sameTax = true;

    private TradeReturnBalance(TradePosting row, BigDecimal rate) {
        this.rate = rate;
        // 关闭调整单不在出入库明细中。它按订单行折算，只能加一次。
        amountFc = Decimals.nz(row.closeAdjust());
        amount = row.closeAdjustBase() == null ? Decimals.money(amountFc.multiply(rate)) : row.closeAdjustBase();
        tax = amount.subtract(Decimals.nz(row.closeAdjustNet()));
    }

    static Map<Long, TradeReturnBalance> of(List<TradePosting> postings, BigDecimal rate) {
        Map<Long, TradeReturnBalance> balances = new HashMap<>();
        for (List<TradePosting> doc : postings.stream().collect(Collectors.groupingBy(TradePosting::docId)).values()) {
            List<BigDecimal> legacy = null;
            if (doc.get(0).amountFc() == null) {
                legacy = Decimals.allocate(doc.get(0).docAmountFc(), doc.stream().map(TradePosting::amount).toList());
            }
            for (int i = 0; i < doc.size(); i++) {
                TradePosting row = doc.get(i);
                TradeReturnBalance balance = balances.computeIfAbsent(row.orderItemId(), k -> new TradeReturnBalance(row, rate));
                balance.sameRate &= rate.compareTo(row.exchangeRate()) == 0;
                balance.sameTax &= row.taxChanged() == 0;
                BigDecimal sign = BigDecimal.valueOf(row.direction());
                BigDecimal netFc = legacy == null ? row.amountFc() : legacy.get(i);
                BigDecimal offFc = row.discountShareFc() == null
                        ? row.discountShare().divide(row.exchangeRate(), 2, RoundingMode.HALF_UP) : row.discountShareFc();
                balance.qty = balance.qty.add(sign.multiply(row.qty()));
                balance.amount = balance.amount.add(sign.multiply(row.amount()));
                balance.tax = balance.tax.add(sign.multiply(row.taxAmount()));
                balance.amountFc = balance.amountFc.add(sign.multiply(netFc));
                balance.share = balance.share.add(sign.multiply(row.discountShare()));
                balance.shareFc = balance.shareFc.add(sign.multiply(offFc));
                balance.lineDiscount = balance.lineDiscount.add(sign.multiply(row.lineDiscount()));
                balance.lineDiscountFc = balance.lineDiscountFc.add(sign.multiply(TradeLineDiscounts.original(row)));
                balance.manualDiscount |= row.discountAdjust().signum() > 0;
            }
        }
        return balances;
    }

    record Adjustment(BigDecimal original, BigDecimal base, BigDecimal tax) {
    }

    /** 合同尾差只能调整未退还的成交额。两币及其税额独立限额，不能因舍入跨越零余额。 */
    Adjustment adjustment(BigDecimal requested, BigDecimal taxRate) {
        if (manualDiscount && amount.signum() <= 0 && amountFc.signum() <= 0) {
            return new Adjustment(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        BigDecimal original = requested.max(amountFc.max(BigDecimal.ZERO).negate());
        BigDecimal base = Decimals.money(original.multiply(rate)).max(amount.max(BigDecimal.ZERO).negate());
        BigDecimal taxDiff = com.lemon.erp.modules.scm.model.ScmConstants.tax(base, taxRate);
        if (base.signum() < 0 && sameTax) {
            // 冲回的税额和不含税额分别不能超过各自的未退余额。
            taxDiff = taxDiff.max(tax.max(BigDecimal.ZERO).negate())
                    .min(base.add(amount.subtract(tax).max(BigDecimal.ZERO))).min(BigDecimal.ZERO);
        }
        return new Adjustment(original, base, taxDiff);
    }

    record Refund(BigDecimal amount, BigDecimal amountFc, BigDecimal share, BigDecimal shareFc,
                  BigDecimal price, BigDecimal grossPrice, BigDecimal lineDiscount, BigDecimal lineDiscountFc, BigDecimal taxAmount) {
    }

    /** 退货单拆成多行时按录入顺序逐次扣减。数量尚未填写时只回显单价 */
    Refund take(BigDecimal requested) {
        BigDecimal n = Decimals.nz(requested);
        BigDecimal netFc = portion(amountFc, n, qty);
        BigDecimal offFc = portion(shareFc, n, qty);
        // 合同汇率相同才冲销原本位币余额。真实汇率变化仍按退货时的合同汇率折算。
        BigDecimal net = sameRate ? portion(amount, n, qty) : Decimals.money(netFc.multiply(rate));
        BigDecimal off = sameRate ? portion(share, n, qty) : Decimals.money(offFc.multiply(rate));
        // 同税率按剩余含税金额分配已记税额，末次同时结清税额及不含税成本。
        BigDecimal taxAmount = sameRate && sameTax ? portion(tax, net, amount).min(net) : null;
        if (taxAmount != null) {
            tax = tax.subtract(taxAmount);
        }
        BigDecimal line = portion(lineDiscount, n, qty);
        BigDecimal lineFc = portion(lineDiscountFc, n, qty);
        BigDecimal unit = n.signum() == 0 ? qty : n;
        BigDecimal subtotal = n.signum() == 0 ? amount : net;
        BigDecimal discount = n.signum() == 0 ? share : off;
        BigDecimal price = unit.signum() <= 0 ? BigDecimal.ZERO : subtotal.divide(unit, 4, RoundingMode.HALF_UP);
        BigDecimal grossPrice = unit.signum() <= 0 ? BigDecimal.ZERO : subtotal.add(discount).divide(unit, 4, RoundingMode.HALF_UP);
        qty = qty.subtract(n);
        amount = amount.subtract(net);
        amountFc = amountFc.subtract(netFc);
        share = share.subtract(off);
        shareFc = shareFc.subtract(offFc);
        lineDiscount = lineDiscount.subtract(line);
        lineDiscountFc = lineDiscountFc.subtract(lineFc);
        return new Refund(net, netFc, off, offFc, price, grossPrice, line, lineFc, taxAmount);
    }
}
