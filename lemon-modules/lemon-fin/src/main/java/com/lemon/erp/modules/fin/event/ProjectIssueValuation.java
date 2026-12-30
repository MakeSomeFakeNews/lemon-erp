package com.lemon.erp.modules.fin.event;

import java.math.BigDecimal;
import java.util.Map;

/** 成本核算凭证中已经分摊舍入差的项目领料金额。与核算、撤销或同期红字记账在同一事务处理。 */
public record ProjectIssueValuation(int period, Long voucherId, Map<Item, BigDecimal> amounts, boolean cancelled) {

    public record Item(Long projectId, Long materialId) {
    }

    public static ProjectIssueValuation cancel(int period, Long voucherId) {
        return new ProjectIssueValuation(period, voucherId, Map.of(), true);
    }
}
