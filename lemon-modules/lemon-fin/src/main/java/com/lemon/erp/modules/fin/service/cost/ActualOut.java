package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockInType;
import com.lemon.erp.modules.wms.model.StockOutType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 移动加权平均、先进先出物料本期出库（扣除退回）的逐笔金额，按去向汇总。
 * 平时各去向按平均出库单价计价；任一去向（含单张工单、单个项目）净退回、或领退相抵而金额不等时，平均单价没有意义，工单、项目、委外等都直接取这里的金额，与物料成本、凭证一致
 */
final class ActualOut {

    enum Kind { ISSUE, SALES, PROJECT, OUTSOURCE, SERVICE, ASSEMBLY, CONSUME, OTHER }

    /** 数量、金额，出库为正、退回为负 */
    record Sum(BigDecimal qty, BigDecimal amount) {
        static final Sum ZERO = new Sum(BigDecimal.ZERO, BigDecimal.ZERO);

        Sum add(Sum o) {
            return new Sum(qty.add(o.qty), amount.add(o.amount));
        }

        /** 净退回，或数量与金额对不上，不能用平均单价表示 */
        boolean returned() {
            return qty.signum() < 0 || qty.signum() != amount.signum() && amount.signum() != 0;
        }
    }

    private final Map<Kind, Sum> kinds = new HashMap<>();
    /** 工单、项目 → 数量、金额，对应不到的键为空 */
    private final Map<Long, Sum> workOrders = new LinkedHashMap<>();
    private final Map<Long, Sum> projects = new LinkedHashMap<>();
    /** 未分类的出库也要单独汇总，避免其红字冲掉其他类别的正向金额。 */
    private final Map<String, Sum> otherCategories = new HashMap<>();

    void add(CostEvent row, BigDecimal qty, BigDecimal amount) {
        Kind kind = kindOf(row);
        kinds.merge(kind, new Sum(qty, amount), Sum::add);
        if (kind == Kind.ISSUE) {
            workOrders.merge(row.issueWoId(), new Sum(qty, amount), Sum::add);
        } else if (kind == Kind.PROJECT) {
            projects.merge(row.projectId(), new Sum(qty, amount), Sum::add);
        } else if (kind == Kind.OTHER) {
            otherCategories.merge(row.ioCategory(), new Sum(qty, amount), Sum::add);
        }
    }

    private static Kind kindOf(CostEvent row) {
        if (row.is(StockInType.PRODUCTION_RETURN) || row.is(StockOutType.PRODUCTION) && row.docKind() == StockBizType.OUT) {
            return Kind.ISSUE;
        }
        return row.is(StockOutType.SALES, StockInType.SALES_RETURN) ? Kind.SALES
                : row.is(StockOutType.PROJECT) ? Kind.PROJECT
                : row.is(StockOutType.OUTSOURCE, StockInType.OUTSOURCE_RETURN) ? Kind.OUTSOURCE
                : row.is(StockOutType.SERVICE) ? Kind.SERVICE
                : row.is(StockOutType.ASSEMBLY) ? Kind.ASSEMBLY
                : row.is(StockOutType.CONSUME) ? Kind.CONSUME : Kind.OTHER;
    }

    /** 是否需要按逐笔金额计价 */
    boolean hasReturned() {
        return kinds.values().stream().anyMatch(Sum::returned) || workOrders.values().stream().anyMatch(Sum::returned)
                || projects.values().stream().anyMatch(Sum::returned) || otherCategories.values().stream().anyMatch(Sum::returned);
    }

    /** 工单本期到目前为止的净领料 */
    Sum workOrder(Long woId) {
        return workOrders.getOrDefault(woId, Sum.ZERO);
    }

    BigDecimal qty(Kind kind) {
        return kinds.getOrDefault(kind, Sum.ZERO).qty();
    }

    BigDecimal amount(Kind kind) {
        return kinds.getOrDefault(kind, Sum.ZERO).amount();
    }

    /** 该去向的平均单价，数量相抵为 0 或金额与数量反号时为 fallback */
    BigDecimal unit(Kind kind, BigDecimal fallback) {
        BigDecimal qty = qty(kind);
        return qty.signum() == 0 || qty.signum() * amount(kind).signum() < 0 ? fallback
                : amount(kind).divide(qty, Valuation.UNIT_SCALE, RoundingMode.HALF_UP);
    }

    /** 领料的差额（退货价差等）没有对应的出库，计入金额最大的工单，保证工单合计等于物料的领料金额 */
    void addIssueDifference(BigDecimal amount) {
        if (amount.signum() != 0) {
            workOrders.entrySet().stream().max(Map.Entry.comparingByValue((a, b) -> a.amount().abs().compareTo(b.amount().abs())))
                    .ifPresent(e -> e.setValue(e.getValue().add(new Sum(BigDecimal.ZERO, amount))));
            kinds.merge(Kind.ISSUE, new Sum(BigDecimal.ZERO, amount), Sum::add);
        }
    }

    /** 每笔领退料都能对应到工单时，工单的材料金额；否则为空，按单价计算 */
    BigDecimal workOrderAmount(Long woId) {
        return workOrders.containsKey(null) ? null : workOrder(woId).amount();
    }

    BigDecimal categoryAmount(String category) {
        return otherCategories.getOrDefault(category, Sum.ZERO).amount();
    }

    Map<Long, BigDecimal> projectAmounts() {
        Map<Long, BigDecimal> amounts = new LinkedHashMap<>();
        projects.forEach((id, sum) -> amounts.put(id, sum.amount()));
        return amounts;
    }
}
