package com.lemon.erp.modules.hr.service;

import com.lemon.erp.modules.hr.dto.PayrollDeptSummary;
import com.lemon.erp.modules.fin.service.FinAccountRuleService;
import com.lemon.erp.modules.fin.model.AccountRole;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.fin.event.VoucherDeletedEvent;
import com.lemon.erp.modules.fin.model.FinConstants;
import com.lemon.erp.modules.fin.model.VoucherLine;
import com.lemon.erp.modules.fin.model.VoucherSource;
import com.lemon.erp.modules.fin.service.FinAccountService;
import com.lemon.erp.modules.fin.service.FinCommissionService;
import com.lemon.erp.modules.fin.service.FinVoucherService;
import com.lemon.erp.modules.hr.dto.AttendanceSummary;
import com.lemon.erp.modules.hr.dto.PayrollAdjustRequest;
import com.lemon.erp.modules.hr.dto.PayrollPayRequest;
import com.lemon.erp.modules.hr.entity.HrEmployee;
import com.lemon.erp.modules.hr.entity.HrPayroll;
import com.lemon.erp.modules.hr.entity.HrPayrollMonth;
import com.lemon.erp.modules.hr.entity.HrPayrollItem;
import com.lemon.erp.modules.hr.entity.HrPerfAppraisal;
import com.lemon.erp.modules.hr.entity.HrSalary;
import com.lemon.erp.modules.hr.entity.HrSocialScheme;
import com.lemon.erp.modules.hr.mapper.HrEmployeeMapper;
import com.lemon.erp.modules.hr.mapper.HrPayrollItemMapper;
import com.lemon.erp.modules.hr.mapper.HrPayrollMapper;
import com.lemon.erp.modules.hr.mapper.HrPerfAppraisalMapper;
import com.lemon.erp.modules.hr.mapper.HrSalaryMapper;
import com.lemon.erp.modules.hr.model.HrRules;
import com.lemon.erp.modules.hr.model.HrDictValues;
import com.lemon.erp.modules.hr.model.PayrollStatus;
import com.lemon.erp.modules.hr.model.PerfGrade;
import com.lemon.erp.modules.wms.service.DocNoService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.lemon.erp.common.util.Decimals.money;

/**
 * 薪酬核算：按月生成工资表（草稿）→ 确认（生成计提凭证）→ 发放（生成发放凭证）。
 * <pre>
 * 在职折算 = 本月在职工作日 / 本月工作日
 * 基本工资 = 基本工资 × 在职折算；津贴补贴 = (岗位津贴 + 其他补贴) × 在职折算
 * 日工资 = (基本工资 + 岗位津贴) / 月计薪天数（默认 21.75），小时工资 = 日工资 / 每日工时（默认 8）
 * 加班费 = Σ 加班小时 × 小时工资 × 倍数（默认工作日 1.5、休息日 2、法定节假日 3）
 * 绩效奖金 = 绩效奖金基数 × 绩效系数（发放月份为本月的已归档考核）
 * 考勤扣款 = 旷工天数 × 日工资 + 事假小时 × 小时工资 + 病假小时 × 小时工资 × 病假扣发比例（默认 40%）+ 迟到早退次数 × 每次扣款（默认 50）
 * 应发 = 基本工资 + 津贴 + 加班费 + 绩效奖金 + 其他奖金 - 考勤扣款
 * 实发 = 应发 - 个人社保 - 个人公积金 - 个税 - 其他扣款
 * </pre>
 * 计薪天数、工时、比例、倍数、扣款、个税基本减除费用和预扣率表是按租户的业务参数（{@link HrRules}）。
 * 计提：借 管理费用-工资（按部门）贷 应付职工薪酬；发放：借 应付职工薪酬，贷 银行存款（实发）、应交个人所得税、其他应付款（社保公积金、其他扣款）
 */
@Service
@RequiredArgsConstructor
public class HrPayrollService {

    /** 工资表审批流程标识 */
    public static final String PROCESS_KEY = "hr_payroll";
    private static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, "hr_payroll:");

    private final HrPayrollMapper payrollMapper;
    private final HrPayrollLock payrollLock;
    private final HrPayrollItemMapper itemMapper;
    private final HrEmployeeMapper employeeMapper;
    private final HrSalaryMapper salaryMapper;
    private final HrPerfAppraisalMapper appraisalMapper;
    private final HrAttendanceService attendanceService;
    private final FinVoucherService voucherService;
    private final FinCommissionService commissionService;
    private final FinAccountService accountService;
    private final FinAccountRuleService accountRules;
    private final DocNoService docNoService;
    private final HrSalaryService salaryService;
    private final ApprovalSupport approvalSupport;
    private final HrSocialService socialService;
    private final HrRuleService ruleService;

    public PageResult<HrPayroll> page(long current, long size, Integer year, String status) {
        Page<HrPayroll> page = Page.of(current, size);
        payrollMapper.selectPageList(page, year == null ? null : year * 100 + 1, year == null ? null : year * 100 + 12, status);
        return PageResult.of(page);
    }

    public HrPayroll detail(Long id, String keyword) {
        HrPayroll p = payrollMapper.selectDetail(id);
        if (p == null) {
            throw new BizException("hr.error.payrollDoesNotExist");
        }
        p.setItems(itemMapper.selectByPayroll(id, keyword));
        return p;
    }

    /**
     * 某月工资表按部门汇总（人数、应发、实发、扣款、单位社保公积金），不含个人明细
     *
     * @param period yyyyMM
     */
    public PayrollDeptSummary deptSummary(int period) {
        HrPayroll p = payrollMapper.selectOne(Wrappers.<HrPayroll>lambdaQuery().eq(HrPayroll::getPeriod, period));
        if (p == null) {
            throw new BizException("hr.error.payrollOfPeriodNotFound", String.valueOf(period));
        }
        return new PayrollDeptSummary(period, p.getStatus(), itemMapper.selectDeptSummary(p.getId()));
    }

    /**
     * 生成工资表：该月已有草稿时重新计算，保留手工调整的其他奖金、其他扣款和备注，已确认的不能重新生成
     *
     * @return 工资表 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long generate(int period) {
        YearMonth ym = HrAttendanceService.toYearMonth(period);
        if (ym.isAfter(YearMonth.now())) {
            throw new BizException("hr.error.cannotGeneratePayrollFutureMonth");
        }
        HrPayrollMonth month = payrollLock.lock(period);
        Map<Long, HrPayrollItem> adjusted = new HashMap<>();
        HrPayroll p = payrollMapper.selectForUpdate(period);
        if (p != null && p.getStatus() != PayrollStatus.DRAFT) {
            throw new BizException("hr.error.payrollHasConfirmedCannotRegenerated", period);
        }
        if (p == null) {
            p = new HrPayroll();
            p.setPayrollNo(docNoService.next(HrDocNos.PAYROLL));
            p.setPeriod(period);
            p.setStatus(PayrollStatus.DRAFT);
            payrollMapper.insert(p);
        } else {
            itemMapper.selectList(Wrappers.<HrPayrollItem>lambdaQuery().eq(HrPayrollItem::getPayrollId, p.getId()))
                    .forEach(i -> adjusted.put(i.getEmployeeId(), i));
            itemMapper.delete(Wrappers.<HrPayrollItem>lambdaQuery().eq(HrPayrollItem::getPayrollId, p.getId()));
        }
        List<HrEmployee> employees = employeeMapper.selectEmployedBetween(ym.atDay(1), ym.atEndOfMonth(), null, null);
        // 按月末生效的薪资计算（调薪按生效日期，补算历史月份也正确）
        Map<Long, HrSalary> salaries = salaryService.effective(employees.stream().map(HrEmployee::getId).toList(),
                YearMonth.of(period / 100, period % 100).atEndOfMonth());
        List<HrEmployee> payable = employees.stream().filter(e -> salaries.containsKey(e.getId())).toList();
        if (payable.isEmpty()) {
            throw new BizException("hr.error.noActiveEmployeesHaveSalaryProfiles");
        }
        Map<Long, PerfGrade> grades = appraisalMapper.selectPayGrades(period).stream()
                .collect(Collectors.toMap(HrPerfAppraisal::getEmployeeId, HrPerfAppraisal::getGrade, (a, b) -> b));
        Map<Long, BigDecimal> pieceWages = new HashMap<>();
        for (Map<String, Object> row : itemMapper.selectPieceWages(ym.atDay(1), ym.atEndOfMonth())) {
            pieceWages.put(((Number) row.get("employeeId")).longValue(), new BigDecimal(row.get("amount").toString()));
        }
        // 销售提成：已确认的提成表按业务员（用户）
        Map<Long, BigDecimal> commissions = commissionService.confirmedAmounts(period);
        Map<Long, Long> userOf = new HashMap<>();
        payable.stream().filter(e -> e.getUserId() != null).forEach(e -> userOf.put(e.getId(), e.getUserId()));
        List<Long> ids = payable.stream().map(HrEmployee::getId).toList();
        Map<Long, HrEmployee> employeeOf = payable.stream().collect(Collectors.toMap(HrEmployee::getId, e -> e));
        Map<Long, BigDecimal> special = socialService.deductionsOf(ids, period);
        Map<Long, HrSocialScheme> schemes = socialService.schemesByIds(salaries.values().stream().map(HrSalary::getSchemeId)
                .filter(java.util.Objects::nonNull).distinct().toList());
        Map<Long, BigDecimal[]> prior = new HashMap<>();
        for (Map<String, Object> row : itemMapper.selectPriorCumulative(ids, period / 100 * 100 + 1, period)) {
            prior.put(((Number) row.get("employeeId")).longValue(), new BigDecimal[]{
                    new BigDecimal(row.get("cumTaxable").toString()), new BigDecimal(row.get("cumTax").toString())});
        }
        HrRules rules = ruleService.current();
        List<HrPayrollItem> items = new ArrayList<>();
        for (AttendanceSummary s : attendanceService.summarize(payable, ym, rules)) {
            HrPayrollItem item = new HrPayrollItem();
            item.setPayrollId(p.getId());
            item.setEmployeeId(s.employeeId());
            item.setDeptId(s.deptId());
            HrPayrollItem before = adjusted.get(s.employeeId());
            item.setOtherBonus(before == null ? BigDecimal.ZERO : Decimals.nz(before.getOtherBonus()));
            item.setOtherDeduct(before == null ? BigDecimal.ZERO : Decimals.nz(before.getOtherDeduct()));
            item.setRemark(before == null ? null : before.getRemark());
            item.setPieceWage(pieceWages.getOrDefault(s.employeeId(), BigDecimal.ZERO));
            Long userId = userOf.get(s.employeeId());
            item.setCommission(userId == null ? BigDecimal.ZERO : commissions.getOrDefault(userId, BigDecimal.ZERO));
            HrSalary salary = salaries.get(s.employeeId());
            item.setSpecialDeduct(special.getOrDefault(s.employeeId(), BigDecimal.ZERO));
            HrEmployee emp = employeeOf.get(s.employeeId());
            calculate(item, salary, s, grades.get(s.employeeId()), salary.getSchemeId() == null ? null : schemes.get(salary.getSchemeId()),
                    prior.getOrDefault(s.employeeId(), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO}), rules,
                    rules.paysSocial(ym, emp.getEntryDate(), emp.getLeaveDate()));
            items.add(item);
        }
        itemMapper.insertBatch(items);
        payrollMapper.updateTotals(p.getId());
        payrollLock.generated(month);
        return p.getId();
    }

    /** 手工调整其他奖金、其他扣款，重新计算个税和实发 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adjust(Long itemId, PayrollAdjustRequest req) {
        // 首次读取只定位工资表。生成草稿会保留表头并替换整批明细，不能用加锁前的数据计税。
        HrPayrollItem before = itemMapper.selectById(itemId);
        if (before == null) {
            throw new BizException("hr.error.payrollLineDoesNotExist");
        }
        HrPayroll payroll = getWithStatus(before.getPayrollId(), PayrollStatus.DRAFT);
        HrPayrollItem item = itemMapper.selectForUpdate(payroll.getId(), itemId);
        if (item == null) {
            throw new BizException("hr.error.payrollLineDoesNotExist");
        }
        BigDecimal bonus = Decimals.nz(req.otherBonus());
        BigDecimal deduct = Decimals.nz(req.otherDeduct());
        HrRules rules = ruleService.current();
        BigDecimal[] prior = prior(item, rules);
        item.setOtherBonus(bonus);
        item.setOtherDeduct(deduct);
        item.setGrossPay(grossPay(item));
        settle(item, prior[0], prior[1], rules);
        int updated = itemMapper.update(Wrappers.<HrPayrollItem>lambdaUpdate()
                .set(HrPayrollItem::getOtherBonus, item.getOtherBonus())
                .set(HrPayrollItem::getOtherDeduct, item.getOtherDeduct())
                .set(HrPayrollItem::getGrossPay, item.getGrossPay())
                .set(HrPayrollItem::getIncomeTax, item.getIncomeTax())
                .set(HrPayrollItem::getCumTaxable, item.getCumTaxable())
                .set(HrPayrollItem::getCumTax, item.getCumTax())
                .set(HrPayrollItem::getNetPay, item.getNetPay())
                .set(HrPayrollItem::getRemark, req.remark())
                .set(HrPayrollItem::getUpdateTime, LocalDateTime.now())
                .eq(HrPayrollItem::getId, itemId).eq(HrPayrollItem::getPayrollId, payroll.getId()));
        if (updated != 1) {
            throw new BizException("hr.error.payrollLineDoesNotExist");
        }
        payrollMapper.updateTotals(payroll.getId());
    }

    /**
     * 确认：锁定工资表，员工可以查看工资条，生成计提凭证（未审核）。发布了「工资表」审批流程时先提交审批（审批中同样锁定考勤），
     * 审批通过后确认
     *
     * @return true 已提交审批，false 已直接确认
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean confirm(Long id) {
        HrPayroll p = requireStatus(lockPayroll(id, true), PayrollStatus.DRAFT);
        if (p.getHeadcount() == 0) {
            throw new BizException("hr.error.payrollHasNoLines");
        }
        return approvalSupport.submit(FLOW, id, Map.of(
                        "period", p.getPeriod(),
                        "headcount", p.getHeadcount(),
                        "amount", p.getGrossTotal() == null ? 0 : p.getGrossTotal().doubleValue()),
                () -> doConfirm(p, PayrollStatus.DRAFT, SecurityUtils.getUserId()),
                () -> StatusTransitions.change(payrollMapper, HrPayroll::getId, id, HrPayroll::getStatus,
                        PayrollStatus.DRAFT, PayrollStatus.APPROVING, "hr.error.payrollStatusHasChangedRefresh"),
                instanceId -> payrollMapper.update(Wrappers.<HrPayroll>lambdaUpdate()
                        .set(HrPayroll::getFlowInstanceId, instanceId).eq(HrPayroll::getId, id)));
    }

    /** 工资表审批结束：通过 → 确认并生成计提凭证；拒绝、撤销 → 草稿 */
    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> {
            // 审批中不能改考勤，只有升级前提交的旧工资表会带失效标记，须拒绝后重新生成
            HrPayroll p = lockPayroll(id, approved);
            if (p == null || p.getStatus() != PayrollStatus.APPROVING) {
                return;
            }
            if (approved) {
                doConfirm(p, PayrollStatus.APPROVING, SecurityUtils.getUserIdOrNull());
            } else {
                StatusTransitions.tryChange(payrollMapper, HrPayroll::getId, p.getId(), HrPayroll::getStatus,
                        PayrollStatus.APPROVING, PayrollStatus.DRAFT);
            }
        });
    }

    private void doConfirm(HrPayroll p, PayrollStatus fromStatus, Long confirmBy) {
        StatusTransitions.change(payrollMapper, HrPayroll::getId, p.getId(), HrPayroll::getStatus,
                fromStatus, PayrollStatus.CONFIRMED,
                w -> w.set(HrPayroll::getConfirmBy, confirmBy).set(HrPayroll::getConfirmTime, LocalDateTime.now()),
                "hr.error.payrollStatusHasChangedRefresh");
        createAccrual(p);
    }

    /** 计提凭证在财务中被删除后重新生成 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void regenerateAccrual(Long id) {
        HrPayroll p = lockPayroll(id, false);
        if (p == null || (p.getStatus() != PayrollStatus.CONFIRMED && p.getStatus() != PayrollStatus.PAID)) {
            throw new BizException("hr.error.accrualVoucherOnlyGeneratedAfterPayroll");
        }
        createAccrual(p);
    }

    /** 确认、审批和补生成均先锁定月份及工资表，不能覆盖已有凭证或重复计提 */
    private void createAccrual(HrPayroll p) {
        if (p.getAccrueVoucherId() != null || voucherService.existsEffective(VoucherSource.SALARY, List.of(p.getPayrollNo()), p.getPayVoucherId())) {
            throw new BizException("hr.error.accrualVoucherAlreadyGenerated");
        }
        String summary = "计提 " + p.getPeriod() / 100 + " 年 " + p.getPeriod() % 100 + " 月工资";  // i18n-ignore 凭证摘要存库
        List<VoucherLine> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> row : itemMapper.selectCostByDept(p.getId())) {
            BigDecimal amount = new BigDecimal(row.get("amount").toString());
            Long deptId = row.get("deptId") == null ? null : ((Number) row.get("deptId")).longValue();
            Long expense = accountRules.accountId(AccountRole.SALARY_EXPENSE, (String) row.get("category"));
            lines.add(VoucherLine.debit(summary, expense, deptId, amount));
            total = total.add(amount);
        }
        lines.add(VoucherLine.credit(summary, accountRules.accountId(AccountRole.SALARY), null, total));
        Long voucherId = voucherService.createGenerated(FinConstants.lastDay(p.getPeriod()), VoucherSource.SALARY, p.getPayrollNo(), lines);
        int linked = payrollMapper.update(Wrappers.<HrPayroll>lambdaUpdate().set(HrPayroll::getAccrueVoucherId, voucherId)
                .eq(HrPayroll::getId, p.getId()).in(HrPayroll::getStatus, PayrollStatus.CONFIRMED, PayrollStatus.PAID)
                .isNull(HrPayroll::getAccrueVoucherId));
        if (linked != 1) {
            throw new BizException("hr.error.payrollStatusHasChangedRefresh");
        }
    }

    /** 取消确认：计提凭证未审核时删除凭证，工资表回到草稿 */
    @Transactional
    public void unconfirm(Long id) {
        HrPayroll p = getWithStatus(id, PayrollStatus.CONFIRMED);
        if (p.getAccrueVoucherId() != null) {
            voucherService.delete(List.of(p.getAccrueVoucherId()));
        }
        StatusTransitions.tryChange(payrollMapper, HrPayroll::getId, id, HrPayroll::getStatus,
                PayrollStatus.CONFIRMED, PayrollStatus.DRAFT,
                w -> w.set(HrPayroll::getConfirmBy, null).set(HrPayroll::getConfirmTime, null).set(HrPayroll::getAccrueVoucherId, null));
    }

    /** 发放：生成发放凭证（未审核） */
    @Transactional
    public void pay(Long id, PayrollPayRequest req) {
        HrPayroll p = getWithStatus(id, PayrollStatus.CONFIRMED);
        if (req.payDate().isBefore(FinConstants.firstDay(p.getPeriod()))) {
            throw new BizException("hr.error.paymentDateCannotEarlierPayrollMonth");
        }
        Long bank = accountService.requireCashAccount(req.accountId(), req.payDate()).getId();
        String summary = "发放 " + p.getPeriod() / 100 + " 年 " + p.getPeriod() % 100 + " 月工资";  // i18n-ignore 凭证摘要存库
        BigDecimal otherDeduct = itemMapper.sumOtherDeduct(id);
        BigDecimal withheld = p.getPersonalTotal().add(p.getCompanyTotal()).add(otherDeduct);
        List<VoucherLine> lines = List.of(
                VoucherLine.debit(summary, accountRules.accountId(AccountRole.SALARY), null, p.getGrossTotal().add(p.getCompanyTotal())),
                VoucherLine.credit(summary, bank, null, p.getNetTotal()),
                VoucherLine.credit(summary, accountRules.accountId(AccountRole.INCOME_TAX), null, p.getTaxTotal()),
                VoucherLine.credit(summary, accountRules.accountId(AccountRole.OTHER_PAYABLE), null, withheld));
        Long voucherId = voucherService.createGenerated(req.payDate(), VoucherSource.SALARY, p.getPayrollNo(),
                lines.stream().filter(l -> !l.isZero()).toList());
        StatusTransitions.change(payrollMapper, HrPayroll::getId, id, HrPayroll::getStatus,
                PayrollStatus.CONFIRMED, PayrollStatus.PAID,
                w -> w.set(HrPayroll::getPayDate, req.payDate()).set(HrPayroll::getPayVoucherId, voucherId),
                "hr.error.payrollStatusHasChangedRefresh");
    }

    @Transactional
    public void delete(Long id) {
        getWithStatus(id, PayrollStatus.DRAFT);
        itemMapper.delete(Wrappers.<HrPayrollItem>lambdaQuery().eq(HrPayrollItem::getPayrollId, id));
        payrollMapper.deleteById(id);
    }

    public List<HrPayrollItem> payslips(Long employeeId) {
        return itemMapper.selectPayslips(employeeId);
    }

    /** 凭证在财务中被删除：解除关联（发放凭证删除后工资表回到已确认，可以重新发放） */
    @EventListener
    public void onVoucherDeleted(VoucherDeletedEvent e) {
        payrollMapper.update(Wrappers.<HrPayroll>lambdaUpdate()
                .set(HrPayroll::getPayVoucherId, null)
                .set(HrPayroll::getPayDate, null)
                .set(HrPayroll::getStatus, PayrollStatus.CONFIRMED)
                .in(HrPayroll::getPayVoucherId, e.voucherIds()));
        payrollMapper.update(Wrappers.<HrPayroll>lambdaUpdate()
                .set(HrPayroll::getAccrueVoucherId, null)
                .in(HrPayroll::getAccrueVoucherId, e.voucherIds()));
    }

    // ---------------------------------------------------------------- 计算

    /**
     * 按薪资档案、考勤汇总、绩效等级计算一名员工的工资。有社保方案时按方案的基数上下限和各险种比例，否则按业务参数中的默认比例
     *
     * @param prior 本年此前的累计应纳税所得额、累计已扣税额
     * @param rules 当前租户的计算规则
     */
    static void calculate(HrPayrollItem item, HrSalary salary, AttendanceSummary s, PerfGrade grade, HrSocialScheme scheme, BigDecimal[] prior,
                          HrRules rules) {
        calculate(item, salary, s, grade, scheme, prior, rules, true);
    }

    /**
     * @param paysSocial 当月是否缴纳社保公积金（入职 / 离职当月按业务参数判断，见 {@link HrRules#paysSocial}），不缴时个人和单位部分都为 0
     */
    static void calculate(HrPayrollItem item, HrSalary salary, AttendanceSummary s, PerfGrade grade, HrSocialScheme scheme, BigDecimal[] prior,
                          HrRules rules, boolean paysSocial) {
        BigDecimal ratio = s.monthDays() == 0 ? BigDecimal.ONE
                : BigDecimal.valueOf(s.shouldDays()).divide(BigDecimal.valueOf(s.monthDays()), 6, RoundingMode.HALF_UP);
        BigDecimal daily = salary.getBaseSalary().add(salary.getPostAllowance()).divide(rules.monthPayDays(), 6, RoundingMode.HALF_UP);
        BigDecimal hourly = daily.divide(rules.dayHours(), 6, RoundingMode.HALF_UP);
        BigDecimal personal = s.leaveHoursOf(HrDictValues.LEAVE_PERSONAL);
        BigDecimal sick = s.leaveHoursOf(HrDictValues.LEAVE_SICK);

        item.setMonthDays(BigDecimal.valueOf(s.monthDays()));
        item.setShouldDays(BigDecimal.valueOf(s.shouldDays()));
        item.setAbsentDays(BigDecimal.valueOf(s.absentDays()));
        item.setLateCount(s.lateCount() + s.earlyCount());
        item.setPersonalHours(personal);
        item.setSickHours(sick);
        item.setOvertimeHours(s.overtimeHours());
        item.setBaseSalary(money(salary.getBaseSalary().multiply(ratio)));
        item.setAllowance(money(salary.getPostAllowance().add(salary.getOtherAllowance()).multiply(ratio)));
        item.setOvertimePay(money(s.overtimeWeighted().multiply(hourly)));
        item.setPerfGrade(grade);
        item.setPerfBonus(money(salary.getPerfBonusBase().multiply(PerfGrade.coefficientOf(grade))));
        item.setAttendanceDeduct(money(daily.multiply(BigDecimal.valueOf(s.absentDays()))
                .add(hourly.multiply(personal))
                .add(hourly.multiply(sick).multiply(rules.sickDeductRate()))
                .add(rules.lateFine().multiply(BigDecimal.valueOf(s.lateCount() + s.earlyCount())))));
        if (item.getPieceWage() == null) {
            item.setPieceWage(BigDecimal.ZERO);
        }
        if (item.getCommission() == null) {
            item.setCommission(BigDecimal.ZERO);
        }
        item.setGrossPay(grossPay(item));
        BigDecimal housingRate = salary.getHousingRate().divide(Decimals.HUNDRED, 4, RoundingMode.HALF_UP);
        if (scheme == null) {
            item.setSocialPersonal(money(salary.getSocialBase().multiply(rules.socialPersonalRate())));
            item.setSocialCompany(money(salary.getSocialBase().multiply(rules.socialCompanyRate())));
            item.setHousingPersonal(money(salary.getHousingBase().multiply(housingRate)));
        } else {
            BigDecimal base = HrSocialScheme.clamp(salary.getSocialBase(), scheme.getBaseMin(), scheme.getBaseMax());
            item.setSocialPersonal(money(base.multiply(scheme.personalRate()).divide(Decimals.HUNDRED, 4, RoundingMode.HALF_UP)));
            item.setSocialCompany(money(base.multiply(scheme.companyRate()).divide(Decimals.HUNDRED, 4, RoundingMode.HALF_UP)));
            BigDecimal housingBase = HrSocialScheme.clamp(salary.getHousingBase(), scheme.getHousingMin(), scheme.getHousingMax());
            item.setHousingPersonal(money(housingBase.multiply(housingRate)));
        }
        if (!paysSocial) {
            item.setSocialPersonal(BigDecimal.ZERO.setScale(2));
            item.setSocialCompany(BigDecimal.ZERO.setScale(2));
            item.setHousingPersonal(BigDecimal.ZERO.setScale(2));
        }
        item.setHousingCompany(item.getHousingPersonal());
        if (item.getSpecialDeduct() == null) {
            item.setSpecialDeduct(BigDecimal.ZERO);
        }
        settle(item, prior[0], prior[1], rules);
    }

    /**
     * 个税（累计预扣法）与实发：本年累计应纳税所得额 = 此前累计 + 本月（应发 − 个人社保公积金 − 专项附加扣除 − 基本减除费用），
     * 本月个税 = 累计应纳税额 − 此前已扣（不小于 0）
     */
    static void settle(HrPayrollItem item, BigDecimal priorTaxable, BigDecimal priorTax, HrRules rules) {
        BigDecimal cumTaxable = priorTaxable.add(monthTaxable(item, rules));
        BigDecimal tax = rules.cumulativeTax(cumTaxable).subtract(priorTax).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        item.setCumTaxable(cumTaxable.setScale(2, RoundingMode.HALF_UP));
        item.setCumTax(priorTax.add(tax));
        item.setIncomeTax(tax);
        item.setNetPay(item.getGrossPay().subtract(item.getSocialPersonal()).subtract(item.getHousingPersonal())
                .subtract(item.getIncomeTax()).subtract(item.getOtherDeduct()));
    }

    private static BigDecimal monthTaxable(HrPayrollItem item, HrRules rules) {
        return item.getGrossPay().subtract(item.getSocialPersonal()).subtract(item.getHousingPersonal())
                .subtract(Decimals.nz(item.getSpecialDeduct())).subtract(rules.taxThreshold());
    }

    /** 应发，不小于 0。生成和手工调整都按各项合计计算，扣款超过应发时不能从截到 0 的金额上加减 */
    private static BigDecimal grossPay(HrPayrollItem item) {
        return item.getBaseSalary().add(item.getAllowance()).add(item.getOvertimePay()).add(item.getPerfBonus())
                .add(Decimals.nz(item.getPieceWage())).add(Decimals.nz(item.getCommission())).add(item.getOtherBonus())
                .subtract(item.getAttendanceDeduct()).max(BigDecimal.ZERO);
    }

    /** 由明细反推此前的累计值（调整时重算个税） */
    private static BigDecimal[] prior(HrPayrollItem item, HrRules rules) {
        BigDecimal cumTaxable = Decimals.nz(item.getCumTaxable());
        BigDecimal cumTax = Decimals.nz(item.getCumTax());
        return new BigDecimal[]{cumTaxable.subtract(monthTaxable(item, rules)), cumTax.subtract(item.getIncomeTax())};
    }

    private HrPayroll lockPayroll(Long id, boolean confirming) {
        HrPayroll before = payrollMapper.selectById(id);
        if (before == null) {
            return null;
        }
        HrPayrollMonth month = payrollLock.lock(before.getPeriod());
        HrPayroll current = payrollMapper.selectForUpdate(before.getPeriod());
        if (current == null || !id.equals(current.getId())) {
            return null;
        }
        if (confirming && month.getAttendanceChanged() != 0) {
            throw new BizException("hr.error.payrollAttendanceChanged", current.getPeriod());
        }
        return current;
    }

    private HrPayroll getWithStatus(Long id, PayrollStatus status) {
        return requireStatus(lockPayroll(id, false), status);
    }

    private static HrPayroll requireStatus(HrPayroll p, PayrollStatus status) {
        if (p == null) {
            throw new BizException("hr.error.payrollDoesNotExist");
        }
        if (p.getStatus() != status) {
            throw new BizException(switch (status) {
                case DRAFT -> "hr.error.onlyDraftPayrollsAdjustedConfirmedDeleted";
                case CONFIRMED -> "hr.error.payrollNotConfirmed";
                default -> "hr.error.invalidPayrollStatus";
            });
        }
        return p;
    }
}
