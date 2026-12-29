package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工单本期各笔领料与之后退料的对应关系：退料按平均领料成本计价，等于从之前每笔领料中退回相同的比例。
 * 领料的成本之后被调整（耗用的批次被采购退货）时，已退回的部分按原比例一起调整
 */
final class IssueReturns {

    /** 一笔退料，同时是退料入库批次的来源标识（按实例区分） */
    final class Return {
        private final CostEvent row;
        private BigDecimal qty;
        private BigDecimal amount;

        Return(CostEvent row, BigDecimal amount) {
            this.row = row;
            this.qty = row.qty();
            this.amount = amount;
        }

        /** 这笔领料的成本全部退入本批，采购退货改为耗用本批时，领退相抵。 */
        boolean fullyReturns(CostEvent issue) {
            return BigDecimal.ONE.compareTo(shares(issue).getOrDefault(this, BigDecimal.ZERO)) == 0;
        }

        /** 扣除原领料与本批相抵的部分。采购退货价差随后随原领料调整，最终只留下实际未退货的成本。 */
        void offset(BigDecimal taken, BigDecimal cost) {
            qty = qty.subtract(taken);
            amount = amount.subtract(cost);
        }

        BigDecimal qty() {
            return qty;
        }

        /** 扣除原领料与本批相抵部分后的入库成本 */
        BigDecimal amount() {
            return amount;
        }

        void adjust(BigDecimal delta) {
            amount = amount.add(delta);
        }

        CostEvent row() {
            return row;
        }
    }

    private static final class Issue {
        /** 尚未退回的比例 */
        private BigDecimal left = BigDecimal.ONE;
        private final Map<Return, BigDecimal> returned = new LinkedHashMap<>();
    }

    private final Map<CostEvent, Issue> issues = new IdentityHashMap<>();
    private final Map<Long, List<Issue>> byWorkOrder = new HashMap<>();
    private final Map<Long, List<Return>> entries = new HashMap<>();

    void issue(CostEvent row) {
        Issue issue = new Issue();
        issues.put(row, issue);
        byWorkOrder.computeIfAbsent(row.issueWoId(), k -> new ArrayList<>()).add(issue);
    }

    /** @param ratio 退回的金额占该工单本期尚未退回的领料的比例，不按领料成本计价的为 0 */
    Return returned(CostEvent row, BigDecimal amount, BigDecimal ratio) {
        Return entry = new Return(row, amount);
        entries.computeIfAbsent(row.issueWoId(), k -> new ArrayList<>()).add(entry);
        if (ratio.signum() > 0) {
            for (Issue issue : byWorkOrder.getOrDefault(row.issueWoId(), List.of())) {
                BigDecimal part = issue.left.multiply(ratio, CostRevaluation.PRECISION);
                issue.returned.put(entry, part);
                issue.left = issue.left.subtract(part);
            }
        }
        return entry;
    }

    /** 一笔领料中由各笔退料退回的比例，不是领料时为空 */
    Map<Return, BigDecimal> shares(CostEvent row) {
        Issue issue = issues.get(row);
        return issue == null ? Map.of() : issue.returned;
    }

    /** 工单本期的各笔退料 */
    List<Return> of(Long workOrderId) {
        return entries.getOrDefault(workOrderId, List.of());
    }
}
