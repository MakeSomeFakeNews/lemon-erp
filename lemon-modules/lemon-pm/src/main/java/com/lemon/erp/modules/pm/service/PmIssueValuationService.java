package com.lemon.erp.modules.pm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.event.ProjectIssueValuation;
import com.lemon.erp.modules.fin.event.ProjectIssueValuation.Item;
import com.lemon.erp.modules.fin.model.FinConstants;
import com.lemon.erp.modules.fin.service.FinVoucherService;
import com.lemon.erp.modules.pm.entity.PmCost;
import com.lemon.erp.modules.pm.entity.PmRevenue;
import com.lemon.erp.modules.pm.mapper.PmCloseMapper;
import com.lemon.erp.modules.pm.mapper.PmCostMapper;
import com.lemon.erp.modules.pm.model.CostSource;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** 领料时暂估，成本核算时将凭证实际分摊额按实发数量分回出库单。核算和项目金额在同一事务生效。 */
@Component
@RequiredArgsConstructor
class PmIssueValuationService {

    private final PmCostMapper costs;
    private final PmCloseMapper closes;
    private final FinVoucherService vouchers;

    @EventListener
    public void onValuation(ProjectIssueValuation event) {
        LocalDate begin = FinConstants.firstDay(event.period());
        LocalDate end = FinConstants.lastDay(event.period());
        List<PmCost> issues = costs.selectList(Wrappers.<PmCost>lambdaQuery().eq(PmCost::getSource, CostSource.ISSUE)
                .between(PmCost::getCostDate, begin, end).orderByAsc(PmCost::getId));
        if (issues.isEmpty()) {
            return;
        }
        Set<Long> projects = issues.stream().map(PmCost::getProjectId).collect(Collectors.toCollection(TreeSet::new));
        // 月结先锁项目再读取已核算金额。若另一事务已持有项目或依赖凭证，不反向等待。
        try {
            closes.lockValuationProjects(projects);
            Map<Long, BigDecimal> amounts = event.cancelled() ? Map.of() : allocate(event, begin, end);
            Set<Long> changed = new TreeSet<>();
            for (PmCost c : issues) {
                BigDecimal estimate = c.getEstimatedAmount() == null ? c.getAmount() : c.getEstimatedAmount();
                BigDecimal actual = event.cancelled() ? estimate : amounts.getOrDefault(c.getId(), BigDecimal.ZERO);
                if (event.cancelled() || c.getEstimatedAmount() != null && c.getAmount().compareTo(actual) != 0) {
                    changed.add(c.getProjectId());
                }
                int rows = costs.update(Wrappers.<PmCost>lambdaUpdate()
                        .set(PmCost::getEstimatedAmount, event.cancelled() ? null : estimate)
                        .set(PmCost::getAmount, actual).set(PmCost::getVoucherId, event.cancelled() ? null : event.voucherId())
                        .eq(PmCost::getId, c.getId()).eq(PmCost::getSource, CostSource.ISSUE));
                if (rows != 1) {
                    throw new BizException("pm.error.closeDetailsChanged");
                }
            }
            if (!changed.isEmpty()) {
                invalidateDrafts(event.period(), changed);
            }
        } catch (PessimisticLockingFailureException ex) {
            throw new BizException("pm.error.closeDetailsChanged");
        }
    }

    private record Issue(Long costId, BigDecimal qty) {
    }

    private Map<Long, BigDecimal> allocate(ProjectIssueValuation event, LocalDate begin, LocalDate end) {
        Map<Item, List<Issue>> groups = new HashMap<>();
        for (Map<String, Object> row : costs.issueMovements(begin, end)) {
            Item key = new Item(((Number) row.get("projectId")).longValue(), ((Number) row.get("materialId")).longValue());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new Issue(((Number) row.get("costId")).longValue(),
                    new BigDecimal(row.get("qty").toString())));
        }
        Map<Long, BigDecimal> amounts = new HashMap<>();
        groups.forEach((key, rows) -> {
            BigDecimal total = event.amounts().getOrDefault(key, BigDecimal.ZERO);
            List<BigDecimal> allocated = Decimals.allocate(total, rows.stream().map(Issue::qty).toList());
            for (int i = 0; i < rows.size(); i++) {
                amounts.merge(rows.get(i).costId(), allocated.get(i), BigDecimal::add);
            }
        });
        return amounts;
    }

    /** 撤销或重算不能留下旧结转。只允许一并撤回系统生成的未审核月结草稿，审核后须由用户先按顺序处理。 */
    private void invalidateDrafts(int period, Set<Long> projects) {
        List<Long> ids = closes.lockHistory(projects).stream()
                .filter(r -> r.getPeriod() >= period && (r.getIssueCost() == null
                        ? r.getCost().signum() != 0 : r.getIssueCost().signum() != 0))
                .map(PmRevenue::getVoucherId).distinct().sorted().toList();
        if (!ids.isEmpty()) {
            if (closes.lockClosingDrafts(ids).size() != ids.size()) {
                throw new BizException("pm.error.withdrawIssueClosing");
            }
            vouchers.delete(ids);
        }
    }
}
