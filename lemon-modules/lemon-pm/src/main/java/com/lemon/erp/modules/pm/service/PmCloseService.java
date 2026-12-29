package com.lemon.erp.modules.pm.service;

import com.lemon.erp.modules.pm.model.ProjectStatus;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.modules.fin.service.FinAccountRuleService;
import com.lemon.erp.modules.fin.model.AccountRole;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.modules.fin.service.FinPeriodService;
import com.lemon.erp.modules.fin.event.ProjectVoucherWithdrawal;
import com.lemon.erp.modules.fin.event.VoucherDeletedEvent;
import com.lemon.erp.modules.fin.model.FinConstants;
import com.lemon.erp.modules.fin.model.VoucherLine;
import com.lemon.erp.modules.fin.model.VoucherSource;
import com.lemon.erp.modules.fin.service.FinVoucherService;
import com.lemon.erp.modules.pm.entity.PmCost;
import com.lemon.erp.modules.pm.entity.PmProject;
import com.lemon.erp.modules.pm.entity.PmRevenue;
import com.lemon.erp.modules.pm.entity.PmTimesheet;
import com.lemon.erp.modules.pm.mapper.PmCloseMapper;
import com.lemon.erp.modules.pm.mapper.PmCostMapper;
import com.lemon.erp.modules.pm.mapper.PmTimesheetMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.lemon.erp.common.util.Decimals.HUNDRED;

/**
 * 项目月结（项目入总账），按项目生成凭证：
 * <ul>
 *   <li>人工：已审批工时成本 借 合同履约成本 / 贷 员工岗位类别对应的薪酬费用科目（工资计提时已计入费用，这里转入项目成本）</li>
 *   <li>费用：已审批的手工费用 借 合同履约成本 / 贷 其他应付款（报销、付款时冲销）；领料成本由成本核算计入</li>
 *   <li>收入：有合同金额的项目按完工进度确认收入 借 合同负债（开票时计入）/ 贷 主营业务收入，
 *       同时把累计实际成本结转 借 主营业务成本 / 贷 合同履约成本</li>
 * </ul>
 * 每次月结只处理未入账的工时、费用和收入、成本的增量；删除月结凭证后可以重新月结。
 * 工时、费用按截至期末未入账的全部入账（不限本期）：以前月份被驳回、本月才审批通过的计入本期凭证，
 * 与结转成本按截至期末的累计已审批成本计算一致，合同履约成本不会出现贷方余额；已入账的有凭证 ID，不会重复入账
 */
@Service
@RequiredArgsConstructor
public class PmCloseService {

    private final PmCloseMapper closeMapper;
    private final PmTimesheetMapper timesheetMapper;
    private final PmCostMapper costMapper;
    private final FinVoucherService voucherService;
    private final FinAccountRuleService accountRules;
    private final FinPeriodService periodService;

    /** 生成分录与标记凭证共用同一组明细。工时按岗位类别归集。 */
    private static final class Costs {
        final List<Long> timesheets = new ArrayList<>();
        final List<Long> expenses = new ArrayList<>();
        final Map<String, BigDecimal> laborByCategory = new LinkedHashMap<>();
        BigDecimal labor = BigDecimal.ZERO;
        BigDecimal expense = BigDecimal.ZERO;
    }

    /** @return 生成的凭证数 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int close(int period) {
        LocalDate end = FinConstants.lastDay(period);
        Set<Long> candidates = new TreeSet<>(closeMapper.selectUnpostedLabor(end));
        candidates.addAll(closeMapper.selectUnpostedExpense(end));
        // 同一期间与财务结账互斥；不同期间也按相同顺序锁项目，防止重复确认同一笔累计收入。
        periodService.lockExistingOpen(period);
        Map<Long, PmProject> projects = new LinkedHashMap<>();
        closeMapper.lockProjects(candidates).forEach(project -> projects.put(project.getId(), project));
        if (projects.isEmpty()) {
            return 0;
        }
        // 项目逐个推进月份。已结到后月的项目不参与本期月结，不能从本期累计成本中扣减后期金额。
        // 对有迟到明细的项目明确提示先撤销后期凭证，其他项目正常处理。
        for (Long projectId : closeMapper.selectLaterProjects(projects.keySet(), period)) {
            if (candidates.contains(projectId)) {
                throw new BizException("pm.error.laterCloseExists", projects.get(projectId).getCode());
            }
            projects.remove(projectId);
        }
        if (projects.isEmpty()) {
            return 0;
        }
        Map<Long, Costs> costs = new LinkedHashMap<>();
        for (Map<String, Object> row : closeMapper.selectLaborLines(projects.keySet(), end)) {
            Costs c = costs.computeIfAbsent(((Number) row.get("projectId")).longValue(), k -> new Costs());
            c.timesheets.add(((Number) row.get("id")).longValue());
            BigDecimal amount = decimal(row.get("amount"));
            c.labor = c.labor.add(amount);
            c.laborByCategory.merge((String) row.get("category"), amount, BigDecimal::add);
        }
        for (Map<String, Object> row : closeMapper.selectExpenseLines(projects.keySet(), end)) {
            Costs c = costs.computeIfAbsent(((Number) row.get("projectId")).longValue(), k -> new Costs());
            c.expenses.add(((Number) row.get("id")).longValue());
            c.expense = c.expense.add(decimal(row.get("amount")));
        }
        Map<Long, List<VoucherLine>> lines = new LinkedHashMap<>();
        Long contractCost = accountRules.accountId(AccountRole.CONTRACT_COST);
        Long otherPayable = accountRules.accountId(AccountRole.OTHER_PAYABLE);
        costs.forEach((projectId, c) -> {
            List<VoucherLine> list = lines.computeIfAbsent(projectId, k -> new ArrayList<>());
            c.laborByCategory.forEach((category, amount) -> {
                if (amount.signum() != 0) {
                    Long expense = accountRules.accountId(AccountRole.SALARY_EXPENSE, category);
                    String summary = "项目人工成本 " + period; // i18n-ignore 凭证摘要存库
                    list.add(VoucherLine.debit(summary, contractCost, null, amount).withProject(projectId));
                    list.add(VoucherLine.credit(summary, expense, null, amount).withProject(projectId));
                }
            });
            if (c.expense.signum() != 0) {
                String summary = "项目费用 " + period; // i18n-ignore 凭证摘要存库
                list.add(VoucherLine.debit(summary, contractCost, null, c.expense).withProject(projectId));
                list.add(VoucherLine.credit(summary, otherPayable, null, c.expense).withProject(projectId));
            }
        });

        // 完工百分比确认收入、结转成本
        Map<Long, PmRevenue> revenues = new HashMap<>();
        Long liability = accountRules.accountId(AccountRole.CONTRACT_LIABILITY);
        Long revenueAccount = accountRules.accountId(AccountRole.REVENUE);
        Long costOfSales = accountRules.accountId(AccountRole.COST_OF_SALES);
        for (Map<String, Object> row : closeMapper.selectRecognition(projects.keySet(), end, period)) {
            Long projectId = ((Number) row.get("projectId")).longValue();
            BigDecimal rate = ProjectStatus.valueOf((String) row.get("status")).isFinished()
                    ? HUNDRED : decimal(row.get("progress")).min(HUNDRED).max(BigDecimal.ZERO);
            BigDecimal taxRate = decimal(row.get("taxRate"));
            BigDecimal contractNet = decimal(row.get("contractAmount"))
                    .multiply(HUNDRED).divide(HUNDRED.add(taxRate), 2, RoundingMode.HALF_UP);
            BigDecimal cumRevenue = contractNet.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal revenue = cumRevenue.subtract(decimal(row.get("recognizedRevenue")));
            // 还没有确认收入（进度为 0）时成本留在合同履约成本中，确认收入后按累计实际成本结转
            // 本次读取后才审批的人工、费用留到下次，不能提前计入累计已结转成本。
            Costs batch = costs.computeIfAbsent(projectId, k -> new Costs());
            // 暂估仅用于预算和在途统计。合同履约成本只结转截至期末核算实际借记的领料金额。
            BigDecimal issues = decimal(row.get("valuedIssues"));
            BigDecimal issueCost = cumRevenue.signum() == 0 ? BigDecimal.ZERO : issues.subtract(decimal(row.get("recognizedIssues")));
            BigDecimal cost = cumRevenue.signum() == 0 ? BigDecimal.ZERO
                    : decimal(row.get("priorCost")).add(issues).add(batch.labor).add(batch.expense).subtract(decimal(row.get("recognizedCost")));
            if (revenue.signum() == 0 && cost.signum() == 0) {
                continue;
            }
            Long customerId = row.get("customerId") == null ? null : ((Number) row.get("customerId")).longValue();
            List<VoucherLine> list = lines.computeIfAbsent(projectId, k -> new ArrayList<>());
            String summary = "完工百分比确认收入 " + period + "（进度 " + rate.stripTrailingZeros().toPlainString() + "%）"; // i18n-ignore 凭证摘要存库
            list.add(VoucherLine.debit(summary, liability, null, revenue).withProject(projectId)
                    .withCustomer(customerId));
            list.add(VoucherLine.credit(summary, revenueAccount, null, revenue).withProject(projectId));
            String costSummary = "结转项目成本 " + period; // i18n-ignore 凭证摘要存库
            list.add(VoucherLine.debit(costSummary, costOfSales, null, cost).withProject(projectId));
            list.add(VoucherLine.credit(costSummary, contractCost, null, cost).withProject(projectId));
            PmRevenue r = new PmRevenue();
            r.setProjectId(projectId);
            r.setPeriod(period);
            r.setCompletionRate(rate);
            r.setCumRevenue(cumRevenue);
            r.setRevenue(revenue);
            r.setCost(cost);
            r.setIssueCost(issueCost);
            revenues.put(projectId, r);
        }

        int count = 0;
        for (Map.Entry<Long, List<VoucherLine>> e : lines.entrySet()) {
            Long projectId = e.getKey();
            PmProject p = projects.get(projectId);
            if (e.getValue().stream().allMatch(VoucherLine::isZero)) {
                continue;
            }
            // 分录带项目所属部门，计入部门预算执行
            Long deptId = p.getDeptId();
            List<VoucherLine> withDept = e.getValue().stream().map(l -> l.deptId() != null ? l : l.withDept(deptId)).toList();
            Long voucherId = voucherService.createGenerated(end, VoucherSource.PROJECT, p.getCode(), withDept);
            Costs batch = costs.get(projectId);
            if ((!batch.timesheets.isEmpty() && closeMapper.markTimesheets(voucherId, projectId, batch.timesheets) != batch.timesheets.size())
                    || (!batch.expenses.isEmpty() && closeMapper.markCosts(voucherId, projectId, batch.expenses) != batch.expenses.size())) {
                throw new BizException("pm.error.closeDetailsChanged");
            }
            PmRevenue r = revenues.getOrDefault(projectId, new PmRevenue());
            r.setProjectId(projectId);
            r.setPeriod(period);
            if (r.getRevenue() == null) {
                r.setRevenue(BigDecimal.ZERO);
                r.setCost(BigDecimal.ZERO);
                r.setIssueCost(BigDecimal.ZERO);
            }
            r.setLaborCost(batch.labor);
            r.setExpenseCost(batch.expense);
            r.setVoucherId(voucherId);
            closeMapper.insert(r);
            count++;
        }
        return count;
    }

    public List<PmRevenue> history(Long projectId) {
        return closeMapper.selectByProject(projectId);
    }

    /** 先按项目顺序互斥，再按月结顺序检查。同月增量也依赖前次累计数，整批撤销末尾多张凭证时允许一起处理。 */
    @EventListener
    public void beforeWithdrawal(ProjectVoucherWithdrawal event) {
        Set<Long> vouchers = Set.copyOf(event.voucherIds());
        Set<Long> projectIds = new TreeSet<>();
        closeMapper.selectList(Wrappers.<PmRevenue>lambdaQuery().select(PmRevenue::getProjectId)
                .in(PmRevenue::getVoucherId, vouchers)).forEach(r -> projectIds.add(r.getProjectId()));
        if (projectIds.isEmpty()) {
            return;
        }
        Map<Long, String> codes = new HashMap<>();
        closeMapper.lockAffectedProjects(projectIds).forEach(p -> codes.put(p.getId(), p.getCode()));
        Set<Long> withdrawing = new TreeSet<>();
        for (PmRevenue row : closeMapper.lockHistory(projectIds)) {
            if (vouchers.contains(row.getVoucherId())) {
                withdrawing.add(row.getProjectId());
            } else if (withdrawing.contains(row.getProjectId())) {
                throw new BizException("pm.error.reverseLaterCloseFirst", codes.get(row.getProjectId()), String.valueOf(row.getPeriod()));
            }
        }
    }

    /** 月结凭证删除后，工时、费用恢复为未入账，收入确认记录删除，可以重新月结 */
    @EventListener
    public void onVoucherDeleted(VoucherDeletedEvent e) {
        timesheetMapper.update(Wrappers.<PmTimesheet>lambdaUpdate().set(PmTimesheet::getVoucherId, null)
                .in(PmTimesheet::getVoucherId, e.voucherIds()));
        costMapper.update(Wrappers.<PmCost>lambdaUpdate().set(PmCost::getVoucherId, null)
                .in(PmCost::getVoucherId, e.voucherIds()));
        closeMapper.delete(Wrappers.<PmRevenue>lambdaQuery().in(PmRevenue::getVoucherId, e.voucherIds()));
    }

    /** 已入总账的工时、费用不能删除或撤销 */
    public static void checkNotPosted(Long voucherId, String what) {
        if (voucherId != null) {
            throw new BizException("pm.error.hasPostedProjectPeriodCloseDelete", Messages.get(what));
        }
    }

    private static BigDecimal decimal(Object v) {
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }
}
