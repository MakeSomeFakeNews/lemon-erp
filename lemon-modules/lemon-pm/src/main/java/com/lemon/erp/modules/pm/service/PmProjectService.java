package com.lemon.erp.modules.pm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.dict.DictLookup;
import com.lemon.erp.framework.org.UserLookup;
import com.lemon.erp.framework.record.ChangeLogger;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.pm.dto.MemberRequest;
import com.lemon.erp.modules.pm.dto.ProjectRequest;
import com.lemon.erp.modules.pm.entity.PmBilling;
import com.lemon.erp.modules.pm.entity.PmBudget;
import com.lemon.erp.modules.pm.entity.PmCost;
import com.lemon.erp.modules.pm.entity.PmMember;
import com.lemon.erp.modules.pm.entity.PmProject;
import com.lemon.erp.modules.pm.entity.PmTask;
import com.lemon.erp.modules.pm.entity.PmTimesheet;
import com.lemon.erp.modules.pm.mapper.PmBillingMapper;
import com.lemon.erp.modules.pm.mapper.PmBudgetMapper;
import com.lemon.erp.modules.pm.mapper.PmCostMapper;
import com.lemon.erp.modules.pm.mapper.PmMemberMapper;
import com.lemon.erp.modules.pm.mapper.PmProjectMapper;
import com.lemon.erp.modules.pm.mapper.PmTaskMapper;
import com.lemon.erp.modules.pm.mapper.PmTimesheetMapper;
import com.lemon.erp.modules.pm.model.BillingStatus;
import com.lemon.erp.modules.pm.model.ProjectStatus;
import com.lemon.erp.modules.pm.model.TimesheetStatus;
import com.lemon.erp.modules.scm.service.ScmCustomerService;
import com.lemon.erp.modules.scm.service.ScmQueryService;
import com.lemon.erp.modules.scm.service.ScmTaxRates;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 项目：规划中 → 进行中 ⇄ 已暂停 → 已完成 → 已关闭。项目经理自动加入成员；
 * 数据权限按负责部门 + 项目经理过滤
 */
@Service
@RequiredArgsConstructor
public class PmProjectService {

    /** 记录变更历史的字段 */
    private static final Map<String, String> CHANGE_FIELDS = ChangeLogger.fields("name", "项目名称", "type", "项目类型", "customerId", "客户ID", "managerId", "项目经理ID", "priority", "优先级",  // i18n-ignore 变更历史存库
            "planStart", "计划开始", "planEnd", "计划结束", "contractAmount", "合同金额", "taxRate", "税率", "budgetAmount", "成本预算");  // i18n-ignore

    /** 项目立项审批流程标识 */
    public static final String PROCESS_KEY = "pm_project";
    static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, "pm_project:");

    /** 默认优先级（业务字典 pm_priority 的内置值） */
    private static final String DEFAULT_PRIORITY = "MEDIUM";

    /** 下拉每页最多返回的条数 */
    public static final int OPTION_LIMIT = 50;

    private final PmProjectMapper projectMapper;
    private final PmMemberMapper memberMapper;
    private final PmTaskMapper taskMapper;
    private final PmTimesheetMapper timesheetMapper;
    private final PmCostMapper costMapper;
    private final PmBudgetMapper budgetMapper;
    private final PmBillingMapper billingMapper;
    private final PmMemberService memberService;
    private final ScmCustomerService customerService;
    private final UserLookup userLookup;
    private final ApprovalSupport approvalSupport;
    private final ChangeLogger changeLogger;
    private final ScmQueryService scmQueryService;
    private final ScmTaxRates taxRates;
    private final DictLookup dictLookup;

    /** @param mine 只看我负责（项目经理）的 */
    @DataPermission(table = "pm_project", deptColumn = "dept_id", userColumn = "manager_id")
    public PageResult<PmProject> page(long current, long size, String keyword, String status, String type, boolean mine, Long customerId) {
        Page<PmProject> page = Page.of(current, size);
        projectMapper.selectPageList(page, keyword, status, type, mine ? SecurityUtils.getUserId() : null, customerId, LocalDate.now());
        return PageResult.of(page);
    }

    public PmProject detail(Long id) {
        PmProject p = projectMapper.selectDetail(id, LocalDate.now());
        if (p == null) {
            throw new BizException("pm.error.projectNotFound");
        }
        return p;
    }

    public PmProject get(Long id) {
        PmProject p = id == null ? null : projectMapper.selectById(id);
        if (p == null) {
            throw new BizException("pm.error.projectNotFound");
        }
        return p;
    }

    /**
     * 项目下拉：未完成的项目，按编码或名称分页搜索；mine 为 true 时只返回我参与的（填报工时）
     *
     * @param ids  指定 ID 时只返回这些项目（含已结束的），用于回显已选的值
     * @param size 每页条数，最多 {@value #OPTION_LIMIT}
     */
    public List<PmProject> options(boolean mine, String keyword, List<Long> ids, long current, long size) {
        boolean byIds = ids != null && !ids.isEmpty();
        Page<PmProject> page = Page.of(byIds ? 1 : Math.max(current, 1), byIds ? OPTION_LIMIT : Math.min(Math.max(size, 1), OPTION_LIMIT), false);
        return projectMapper.selectOptions(page, mine && !byIds ? SecurityUtils.getUserId() : null,
                StringUtils.hasText(keyword) ? keyword.trim() : null, byIds ? ids : null);
    }

    @Transactional
    public Long create(ProjectRequest req) {
        PmProject p = new PmProject();
        fill(p, req, null);
        p.setStatus(ProjectStatus.PLANNING);
        p.setBudgetAmount(BigDecimal.ZERO);
        p.setProgress(BigDecimal.ZERO);
        projectMapper.insert(p);
        memberService.addManager(p.getId(), p.getManagerId(), p.getPlanStart());
        return p.getId();
    }

    @Transactional
    public void update(Long id, ProjectRequest req) {
        Object before = projectMapper.selectById(id);
        PmProject old = get(id);
        if (old.getStatus() == ProjectStatus.CLOSED) {
            throw new BizException("pm.error.closedProjectsCannotModified");
        }
        PmProject p = new PmProject();
        fill(p, req, old);
        projectMapper.update(Wrappers.<PmProject>lambdaUpdate()
                .set(PmProject::getCode, p.getCode())
                .set(PmProject::getName, p.getName())
                .set(PmProject::getType, p.getType())
                .set(PmProject::getCustomerId, p.getCustomerId())
                .set(PmProject::getOpportunityId, p.getOpportunityId())
                .set(PmProject::getManagerId, p.getManagerId())
                .set(PmProject::getDeptId, p.getDeptId())
                .set(PmProject::getPriority, p.getPriority())
                .set(PmProject::getPlanStart, p.getPlanStart())
                .set(PmProject::getPlanEnd, p.getPlanEnd())
                .set(PmProject::getContractAmount, p.getContractAmount())
                .set(PmProject::getTaxRate, p.getTaxRate())
                .set(PmProject::getDescription, p.getDescription())
                .set(PmProject::getUpdateTime, LocalDateTime.now())
                .eq(PmProject::getId, id));
        if (!Objects.equals(old.getManagerId(), p.getManagerId())) {
            memberService.addManager(id, p.getManagerId(), LocalDate.now());
        }
        changeLogger.log("pm_project", id, before, projectMapper.selectById(id), CHANGE_FIELDS);
    }

    /**
     * 状态流转：启动、暂停、恢复、完成、关闭。发布了「项目立项」审批流程时，规划中的项目启动需要审批（审批中 → 进行中）
     *
     * @return true 已提交立项审批
     */
    @Transactional
    public boolean changeStatus(Long id, ProjectStatus status) {
        PmProject p = get(id);
        // 流程未发布时（submit 返回 false）按普通状态流转直接启动
        if (status == ProjectStatus.ACTIVE && p.getStatus() == ProjectStatus.PLANNING && approvalSupport.submit(FLOW, id, flowVariables(p),
                () -> { },
                () -> StatusTransitions.change(projectMapper, PmProject::getId, id, PmProject::getStatus,
                        ProjectStatus.PLANNING, ProjectStatus.APPROVING, "pm.error.projectStatusHasChangedRefresh"),
                instanceId -> projectMapper.update(Wrappers.<PmProject>lambdaUpdate()
                        .set(PmProject::getFlowInstanceId, instanceId).eq(PmProject::getId, id)))) {
            return true;
        }
        if (status == null || !status.allowedFrom().contains(p.getStatus())) {
            throw new BizException("pm.error.operationNotAllowedCurrentProjectStatus");
        }
        if (status.isFinished() && timesheetMapper.exists(Wrappers.<PmTimesheet>lambdaQuery()
                .eq(PmTimesheet::getProjectId, id).eq(PmTimesheet::getStatus, TimesheetStatus.SUBMITTED))) {
            throw new BizException("pm.error.projectHasTimesheetsPendingApprovalApprove");
        }
        if (status == ProjectStatus.FINISHED && billingMapper.exists(Wrappers.<PmBilling>lambdaQuery()
                .eq(PmBilling::getProjectId, id).eq(PmBilling::getStatus, BillingStatus.PLANNED))) {
            throw new BizException("pm.error.projectHasUninvoicedBillingPlansInvoice");
        }
        projectMapper.update(Wrappers.<PmProject>lambdaUpdate()
                .set(PmProject::getStatus, status)
                .set(status == ProjectStatus.ACTIVE && p.getActualStart() == null, PmProject::getActualStart, LocalDate.now())
                .set(status == ProjectStatus.FINISHED, PmProject::getActualEnd, LocalDate.now())
                .set(PmProject::getUpdateTime, LocalDateTime.now())
                .eq(PmProject::getId, id)
                .eq(PmProject::getStatus, p.getStatus()));
        return false;
    }

    /** 立项审批结束：通过 → 进行中；拒绝、撤销 → 规划中 */
    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> StatusTransitions.tryChange(projectMapper, PmProject::getId, id, PmProject::getStatus,
                ProjectStatus.APPROVING, approved ? ProjectStatus.ACTIVE : ProjectStatus.PLANNING,
                w -> w.set(approved, PmProject::getActualStart, LocalDate.now()).set(PmProject::getUpdateTime, LocalDateTime.now())));
    }

    /** 立项审批的流程变量（与 PmFlowBusinesses 声明一致） */
    private static Map<String, Object> flowVariables(PmProject p) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("projectCode", p.getCode());
        vars.put("contractAmount", p.getContractAmount() == null ? 0 : p.getContractAmount().doubleValue());
        vars.put("budgetAmount", p.getBudgetAmount() == null ? 0 : p.getBudgetAmount().doubleValue());
        vars.put("type", p.getType() == null ? "" : p.getType());
        return vars;
    }

    /** 只能删除规划中、没有工时和费用的项目 */
    @Transactional
    public void delete(List<Long> ids) {
        for (Long id : ids) {
            PmProject p = get(id);
            if (p.getStatus() != ProjectStatus.PLANNING) {
                throw new BizException("pm.error.projectHasStartedCannotDeleted", p.getName());
            }
            if (timesheetMapper.exists(Wrappers.<PmTimesheet>lambdaQuery().eq(PmTimesheet::getProjectId, id))
                    || costMapper.exists(Wrappers.<PmCost>lambdaQuery().eq(PmCost::getProjectId, id))
                    || billingMapper.exists(Wrappers.<PmBilling>lambdaQuery().eq(PmBilling::getProjectId, id).eq(PmBilling::getStatus, BillingStatus.BILLED))) {
                throw new BizException("pm.error.projectHasTimesheetsExpensesInvoicesCannot", p.getName());
            }
        }
        taskMapper.delete(Wrappers.<PmTask>lambdaQuery().in(PmTask::getProjectId, ids));
        memberMapper.delete(Wrappers.<PmMember>lambdaQuery().in(PmMember::getProjectId, ids));
        budgetMapper.delete(Wrappers.<PmBudget>lambdaQuery().in(PmBudget::getProjectId, ids));
        billingMapper.delete(Wrappers.<PmBilling>lambdaQuery().in(PmBilling::getProjectId, ids));
        projectMapper.deleteByIds(ids);
    }

    /** 未关闭、未完成的项目（录入工时、费用、领料） */
    PmProject getOpen(Long id) {
        PmProject p = get(id);
        if (p.getStatus().isFinished()) {
            throw new BizException("pm.error.projectFinishedClosed");
        }
        return p;
    }

    private void fill(PmProject p, ProjectRequest req, PmProject old) {
        Long selfId = old == null ? null : old.getId();
        PmProject exist = projectMapper.selectOne(Wrappers.<PmProject>lambdaQuery().eq(PmProject::getCode, req.code()));
        if (exist != null && !Objects.equals(exist.getId(), selfId)) {
            throw new BizException("pm.error.projectCodeAlreadyExists");
        }
        dictLookup.check("pm_project_type", req.type(), "pm.label.projectType");
        dictLookup.check("pm_priority", req.priority(), "pm.label.priority");
        if (req.planEnd().isBefore(req.planStart())) {
            throw new BizException("pm.error.plannedEndDateCannotEarlierPlanned");
        }
        Long customerId = req.customerId();
        Long orderId = old == null ? req.salesOrderId() : old.getSalesOrderId();
        BigDecimal contract = req.contractAmount();
        BigDecimal rate = req.taxRate();
        if (old != null) {
            // 编辑未传值时保留项目原值，避免修改业务参数后重算已立项的合同。
            contract = contract == null ? old.getContractAmount() : contract;
            rate = rate == null ? old.getTaxRate() : rate;
        }
        String invoiceKind = null;
        if (orderId != null) {
            ScmQueryService.ProjectOrder order = scmQueryService.salesOrder(orderId);
            if (order == null) {
                throw new BizException("pm.error.salesOrderNotFound");
            }
            if (projectMapper.exists(Wrappers.<PmProject>lambdaQuery().eq(PmProject::getSalesOrderId, orderId)
                    .ne(selfId != null, PmProject::getId, selfId))) {
                throw new BizException("pm.error.salesOrderAlreadyLinkedProject", order.orderNo());
            }
            customerId = order.partnerId();
            invoiceKind = order.invoiceKind();
            contract = contract == null ? order.totalAmount() : contract;
        }
        if (customerId != null) {
            customerService.get(customerId);
        }
        UserLookup.UserBrief manager = userLookup.require(
                req.managerId() != null ? req.managerId() : SecurityUtils.getUserId(), "pm.error.projectManagerNotFound");
        p.setCode(req.code());
        p.setName(req.name().trim());
        p.setType(req.type());
        p.setCustomerId(customerId);
        p.setOpportunityId(req.opportunityId());
        p.setSalesOrderId(orderId);
        p.setBudgetControl(Integer.valueOf(1).equals(req.budgetControl()) ? 1 : 0);
        p.setManagerId(manager.id());
        p.setDeptId(manager.deptId());
        p.setPriority(req.priority() == null || req.priority().isBlank() ? DEFAULT_PRIORITY : req.priority());
        p.setPlanStart(req.planStart());
        p.setPlanEnd(req.planEnd());
        p.setContractAmount(Decimals.nz(contract));
        p.setTaxRate(taxRates.resolve(rate, invoiceKind));
        p.setDescription(req.description());
    }

    static MemberRequest managerMember(Long userId, LocalDate joinDate) {
        return new MemberRequest(userId, PmMemberService.ROLE_MANAGER, 100, null, joinDate, null, null);
    }
}
