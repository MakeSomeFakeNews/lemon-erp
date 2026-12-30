package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.DetailLines;
import com.lemon.erp.framework.data.Sort;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.framework.data.Sorts;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.record.ChangeLogger;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.workflow.ApprovalFlow;
import com.lemon.erp.framework.workflow.ApprovalSupport;
import com.lemon.erp.framework.workflow.FlowFinishedEvent;
import com.lemon.erp.modules.fin.dto.VoucherEntryRequest;
import com.lemon.erp.modules.fin.dto.VoucherQuery;
import com.lemon.erp.modules.fin.dto.VoucherRequest;
import com.lemon.erp.modules.fin.entity.FinAccount;
import com.lemon.erp.modules.fin.entity.FinAdvanceApply;
import com.lemon.erp.modules.fin.entity.FinBill;
import com.lemon.erp.modules.fin.entity.FinDepreciation;
import com.lemon.erp.modules.fin.entity.FinSettlement;
import com.lemon.erp.modules.fin.entity.FinVoucher;
import com.lemon.erp.modules.fin.entity.FinVoucherEntry;
import com.lemon.erp.modules.fin.event.ProjectIssueValuation;
import com.lemon.erp.modules.fin.event.ProjectVoucherWithdrawal;
import com.lemon.erp.modules.fin.event.VoucherDeletedEvent;
import com.lemon.erp.modules.fin.mapper.FinAdvanceApplyMapper;
import com.lemon.erp.modules.fin.mapper.FinBillMapper;
import com.lemon.erp.modules.fin.mapper.FinDepreciationMapper;
import com.lemon.erp.modules.fin.mapper.FinSettlementMapper;
import com.lemon.erp.modules.fin.mapper.FinVoucherEntryMapper;
import com.lemon.erp.modules.fin.mapper.FinVoucherMapper;
import com.lemon.erp.modules.fin.model.AuxItem;
import com.lemon.erp.modules.fin.model.VoucherLine;
import com.lemon.erp.modules.fin.model.VoucherSource;
import com.lemon.erp.modules.fin.model.VoucherStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.lemon.erp.modules.fin.model.FinConstants.periodOf;

/**
 * 记账凭证：未审核 → 已审核 → 已记账，只有已记账的凭证进入账簿和报表；所在期间结账后不能再做任何修改。
 * 记账不可逆（issue #207，《会计软件基本功能和服务规范》第二十一条）：已记账的凭证不能取消记账、修改、删除，只能红字冲销；
 * 红字凭证记账后，来源单据可以重新生成凭证，见 {@link #isCorrected}。
 * 凭证号按期间连续编号（记-0001），由会计期间的流水分配。
 * 业务生成的凭证（应收应付、收付款、折旧）删除后，来源单据可以重新生成
 */
@Service
@RequiredArgsConstructor
public class FinVoucherService {

    /** 记录变更历史的字段 */
    private static final Map<String, String> CHANGE_FIELDS = ChangeLogger.fields("voucherDate", "凭证日期", "voucherNo", "凭证号", "summary", "摘要", "totalDebit", "借方合计", "attachmentCount", "附单据数"); // i18n-ignore

    /** 凭证审批流程标识 */
    public static final String PROCESS_KEY = "fin_voucher";
    static final ApprovalFlow FLOW = new ApprovalFlow(PROCESS_KEY, "fin_voucher:");

    private static final String WORD = "记"; // i18n-ignore

    private final FinVoucherMapper voucherMapper;
    private final FinVoucherEntryMapper entryMapper;
    private final FinPeriodService periodService;
    private final FinAccountService accountService;
    private final FinBillMapper billMapper;
    private final FinSettlementMapper settlementMapper;
    private final FinAdvanceApplyMapper applyMapper;
    private final FinDepreciationMapper depreciationMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final ApprovalSupport approvalSupport;
    private final ChangeLogger changeLogger;
    private final BizRules bizRules;

    /** 凭证列表可排序的列（issue #160），与前端列的 sortField 一致 */
    public static final Sorts.Fields SORT_FIELDS = Sorts.fields("voucherNo", "voucherDate", "summary", "amount", "status", "source");

    /** sort 为列头排序（字段见 {@link #SORT_FIELDS}），为空时按期间、凭证号倒序 */
    public PageResult<FinVoucher> page(long current, long size, VoucherQuery query, SortParam sort) {
        Sort order = SORT_FIELDS.resolve(sort);
        Page<FinVoucher> page = Page.of(current, size);
        voucherMapper.selectPageList(page, query, order);
        return PageResult.of(page);
    }

    public FinVoucher detail(Long id) {
        FinVoucher voucher = voucherMapper.selectDetail(id);
        if (voucher == null) {
            throw new BizException("fin.error.voucherNotFound");
        }
        voucher.setEntries(entryMapper.selectByVoucherId(id));
        return voucher;
    }

    /** @return 新凭证 ID */
    @Transactional
    public Long create(VoucherRequest req) {
        List<VoucherLine> lines = toLines(req.entries());
        checkAux(lines);
        return insert(req.voucherDate(), req.attachmentCount(), lines, VoucherSource.MANUAL, null, VoucherStatus.DRAFT);
    }

    /** 修改未审核的凭证；改到其他期间时重新分配凭证号 */
    @Transactional
    public void update(Long id, VoucherRequest req) {
        FinVoucher old = getWithStatus(id, VoucherStatus.DRAFT);
        if (old.getSourceType() != VoucherSource.MANUAL) {
            throw new BizException("fin.error.vouchersGeneratedBusinessDocumentsCannotModified");
        }
        List<VoucherLine> lines = toLines(req.entries());
        checkAux(lines);
        List<FinVoucherEntry> entries = validate(lines);
        int period = periodOf(req.voucherDate());
        LambdaUpdateWrapper<FinVoucher> update = Wrappers.<FinVoucher>lambdaUpdate()
                .set(FinVoucher::getVoucherDate, req.voucherDate())
                .set(FinVoucher::getAttachmentCount, req.attachmentCount() == null ? 0 : req.attachmentCount())
                .set(FinVoucher::getSummary, lines.get(0).summary())
                .set(FinVoucher::getTotalDebit, total(entries, true))
                .set(FinVoucher::getTotalCredit, total(entries, false))
                .set(FinVoucher::getUpdateTime, LocalDateTime.now())
                .eq(FinVoucher::getId, id)
                .eq(FinVoucher::getStatus, VoucherStatus.DRAFT);
        periodService.checkOpen(old.getPeriod());
        if (period != old.getPeriod()) {
            int seq = periodService.nextVoucherSeq(period);
            update.set(FinVoucher::getPeriod, period).set(FinVoucher::getVoucherSeq, seq).set(FinVoucher::getVoucherNo, voucherNo(seq));
        }
        voucherMapper.update(update);
        DetailLines.replace(entryMapper, FinVoucherEntry::getVoucherId, id, entries, FinVoucherEntry::setVoucherId, entryMapper::insertBatch);
        changeLogger.log("fin_voucher", id, old, voucherMapper.selectById(id), CHANGE_FIELDS);
    }

    /** 删除未审核的凭证，解除来源单据的关联 */
    @Transactional
    public void delete(List<Long> ids) {
        List<FinVoucher> vouchers = sorted(ids).stream().map(id -> getWithStatus(id, VoucherStatus.DRAFT)).toList();
        for (FinVoucher v : vouchers) {
            periodService.checkOpen(v.getPeriod());
            if (UNDELETABLE_SOURCES.contains(v.getSourceType())) {
                throw new BizException("fin.error.voucherGeneratedCannotDeletedCancelBusiness",
                        v.getVoucherNo(), Messages.get(sourceLabel(v.getSourceType())), v.getSourceNo());
            }
        }
        checkProjectWithdrawal(vouchers);
        // 删除未记账的红字冲销凭证后，原凭证可以重新冲销
        List<Long> originals = vouchers.stream().map(FinVoucher::getReversalOf).filter(Objects::nonNull).toList();
        if (!originals.isEmpty()) {
            voucherMapper.update(Wrappers.<FinVoucher>lambdaUpdate().set(FinVoucher::getReversed, 0).in(FinVoucher::getId, originals));
        }
        vouchers.forEach(this::remove);
        unlink(ids);
    }

    /** 解除来源单据与凭证的关联，来源单据可以重新生成凭证。凭证已删除或已红字更正时调用 */
    private void unlink(List<Long> ids) {
        billMapper.update(Wrappers.<FinBill>lambdaUpdate().set(FinBill::getVoucherId, null).in(FinBill::getVoucherId, ids));
        settlementMapper.update(Wrappers.<FinSettlement>lambdaUpdate().set(FinSettlement::getVoucherId, null).in(FinSettlement::getVoucherId, ids));
        // 收付款中冲抵预收预付的分录在收付款凭证中
        applyMapper.update(Wrappers.<FinAdvanceApply>lambdaUpdate().set(FinAdvanceApply::getVoucherId, null).in(FinAdvanceApply::getVoucherId, ids));
        depreciationMapper.update(Wrappers.<FinDepreciation>lambdaUpdate().set(FinDepreciation::getVoucherId, null).in(FinDepreciation::getVoucherId, ids));
        eventPublisher.publishEvent(new VoucherDeletedEvent(ids));
    }

    /** 凭证已记账且没有红字更正：来源单据不能撤销 */
    public boolean isPostedEffective(Long id) {
        FinVoucher v = voucherMapper.selectById(id);
        return v != null && v.getStatus() == VoucherStatus.POSTED && !isCorrected(v);
    }

    /**
     * 凭证是否已红字更正：红字凭证已记账，并且与原凭证在同一期间（两张凭证在本期相抵，来源单据可以撤销或重新生成凭证）。
     * 跨期冲销的不算：重新生成的凭证仍在原期间，会使原期间多计、冲销的期间少计，需手工编制更正凭证
     */
    public boolean isCorrected(FinVoucher v) {
        return v.getStatus() == VoucherStatus.POSTED && Integer.valueOf(1).equals(v.getReversed())
                && voucherMapper.exists(Wrappers.<FinVoucher>lambdaQuery().eq(FinVoucher::getPeriod, v.getPeriod())
                .eq(FinVoucher::getReversalOf, v.getId()).eq(FinVoucher::getStatus, VoucherStatus.POSTED));
    }

    /** 是否有该来源单号的有效凭证（不含已红字更正的）：每期只能生成一次的凭证（结转增值税、期末调汇）据此判断 */
    public boolean existsEffective(VoucherSource source, List<String> sourceNos) {
        return existsEffective(source, sourceNos, null);
    }

    /** 同一来源下的另一类凭证可按已知 ID 排除，例如同一工资表的发放凭证不属于计提 */
    public boolean existsEffective(VoucherSource source, List<String> sourceNos, Long excludedId) {
        return voucherMapper.selectList(Wrappers.<FinVoucher>lambdaQuery().eq(FinVoucher::getSourceType, source)
                .in(FinVoucher::getSourceNo, sourceNos).ne(excludedId != null, FinVoucher::getId, excludedId))
                .stream().anyMatch(v -> !isCorrected(v));
    }

    /** 业务单据撤销时删除其生成的凭证（只能是未审核的），不受来源限制；已红字更正的凭证保留，不影响撤销 */
    @Transactional
    public void deleteOwned(Long id) {
        deleteLockedOwned(lockOwned(id));
    }

    /** 删除业务单据需要等原凭证解锁时，先锁凭证，待主单校验通过后再真正删除 */
    FinVoucher lockOwned(Long id) {
        return id == null ? null : voucherMapper.selectForUpdate(id);
    }

    void deleteLockedOwned(FinVoucher v) {
        if (v == null || isCorrected(v)) {
            return;
        }
        if (v.getStatus() != VoucherStatus.DRAFT) {
            throw new BizException("fin.error.voucherApprovedUnapproveReverseFirst", v.getVoucherNo());
        }
        periodService.checkOpen(v.getPeriod());
        remove(v);
    }

    /** 物理删除凭证的唯一入口：只删除未审核的（已锁定），已审核、已记账的凭证和分录不会被删除 */
    private void remove(FinVoucher v) {
        if (voucherMapper.delete(Wrappers.<FinVoucher>lambdaQuery().eq(FinVoucher::getId, v.getId())
                .eq(FinVoucher::getStatus, VoucherStatus.DRAFT)) == 0) {
            throw new BizException("fin.error.statusVoucherHasChangedRefresh", v.getVoucherNo());
        }
        entryMapper.delete(Wrappers.<FinVoucherEntry>lambdaQuery().eq(FinVoucherEntry::getVoucherId, v.getId()));
    }

    /** 按 ID 顺序逐张锁定，避免批量操作互相等待 */
    private static List<Long> sorted(List<Long> ids) {
        return ids.stream().distinct().sorted().toList();
    }

    /** 成本结转、预收预付、坏账、报销、借款、票据、调拨、其他收支、应收应付对冲生成的凭证与业务单据联动，不能直接删除 */
    private static final java.util.Set<VoucherSource> UNDELETABLE_SOURCES = java.util.EnumSet.of(VoucherSource.ADVANCE,
            VoucherSource.COST, VoucherSource.BAD_DEBT, VoucherSource.CLAIM, VoucherSource.LOAN,
            VoucherSource.NOTE, VoucherSource.TRANSFER, VoucherSource.INCOME_EXPENSE, VoucherSource.NETTING);

    private static String sourceLabel(VoucherSource source) {
        return switch (source) {
            case COST -> "fin.label.costAccounting";
            case ADVANCE -> "fin.label.advanceReceiptPayment";
            case BAD_DEBT -> "fin.label.badDebtWriteOff";
            case CLAIM -> "fin.label.expenseClaim";
            case LOAN -> "fin.label.employeeLoan";
            case NOTE -> "fin.label.note";
            case TRANSFER -> "fin.label.fundTransfer";
            case INCOME_EXPENSE -> "fin.label.incomeExpenseDoc";
            case NETTING -> "fin.label.nettingDoc";
            default -> source.name();
        };
    }

    /**
     * 红字冲销：为已记账的凭证生成一张红字凭证（同科目、同方向、金额为负数，未审核），原凭证标记为已冲销
     *
     * @return 红字凭证 ID
     */
    @Transactional
    public Long reverse(Long id, LocalDate date) {
        FinVoucher v = getWithStatus(id, VoucherStatus.POSTED, "fin.error.onlyPostedVouchersReversed");
        if (v.getSourceType() == VoucherSource.CLOSE) {
            throw new BizException("fin.error.profitLossClosingVouchersGeneratedPeriod");
        }
        if (v.getReversalOf() != null) {
            throw new BizException("fin.error.reversalVoucherCannotReversedAgain");
        }
        LocalDate d = date == null ? LocalDate.now() : date;
        // 先取凭证期间锁，再检查项目依赖，与项目月结保持相同的锁顺序。
        Long redId = insertReversal(v, d, VoucherSource.REVERSAL, VoucherStatus.DRAFT);
        if (periodOf(d) == v.getPeriod()) {
            checkProjectWithdrawal(List.of(v));
        }
        return redId;
    }

    private void checkProjectWithdrawal(List<FinVoucher> originals) {
        List<Long> ids = originals.stream().filter(v -> v.getSourceType() == VoucherSource.PROJECT)
                .map(FinVoucher::getId).toList();
        if (!ids.isEmpty()) {
            eventPublisher.publishEvent(new ProjectVoucherWithdrawal(ids));
        }
    }

    /** 原凭证标记为已冲销，生成同科目、同方向、金额为负数的红字凭证 */
    private Long insertReversal(FinVoucher v, LocalDate d, VoucherSource source, VoucherStatus status) {
        Long id = v.getId();
        periodService.checkOpen(periodOf(d));
        StatusTransitions.change(voucherMapper, FinVoucher::getId, id, FinVoucher::getReversed, 0, 1,
                "fin.error.voucherHasAlreadyReversed", v.getVoucherNo());
        List<VoucherLine> lines = entryMapper.selectList(Wrappers.<FinVoucherEntry>lambdaQuery().eq(FinVoucherEntry::getVoucherId, id)
                        .orderByAsc(FinVoucherEntry::getSeq)).stream()
                .map(e -> new VoucherLine("冲销 " + v.getPeriod() // i18n-ignore
                         + " " + v.getVoucherNo() + " " + e.getSummary(), e.getAccountId(), e.getDeptId(),
                        e.getDebit().negate(), e.getCredit().negate(), e.getProjectId(), e.getCustomerId(), e.getSupplierId(), e.getMaterialId()))
                .toList();
        Long redId = insert(d, 0, lines, source, v.getVoucherNo(), status);
        voucherMapper.update(Wrappers.<FinVoucher>lambdaUpdate().set(FinVoucher::getReversalOf, id).eq(FinVoucher::getId, redId));
        return redId;
    }

    /** 审核：未审核 → 已审核。发布了凭证审批流程时不能直接审核，由制单人提交审批 */
    @Transactional
    public void audit(List<Long> ids) {
        if (approvalSupport.isAvailable(FLOW)) {
            throw new BizException("fin.error.voucherApprovalWorkflowEnabledSubmitApproval");
        }
        transit(ids, VoucherStatus.DRAFT, VoucherStatus.AUDITED, "fin.error.onlyUnapprovedVouchersApproved");
    }

    /** 提交审批（发布了凭证审批流程时）：未审核 → 审批中，每张凭证一个流程 */
    @Transactional
    public void submit(List<Long> ids) {
        if (!approvalSupport.isAvailable(FLOW)) {
            throw new BizException("fin.error.noVoucherApprovalWorkflowDeployedApprove");
        }
        for (Long id : sorted(ids)) {
            FinVoucher v = getWithStatus(id, VoucherStatus.DRAFT, "fin.error.onlyUnapprovedVouchersSubmitted");
            periodService.checkOpen(v.getPeriod());
            approvalSupport.start(FLOW, id, Map.of(
                            "amount", v.getTotalDebit() == null ? 0 : v.getTotalDebit().doubleValue(),
                            "voucherNo", v.getVoucherNo(),
                            "sourceType", v.getSourceType() == null ? "" : v.getSourceType().name()),
                    () -> StatusTransitions.change(voucherMapper, FinVoucher::getId, id, FinVoucher::getStatus,
                            VoucherStatus.DRAFT, VoucherStatus.APPROVING, "fin.error.statusVoucherHasChangedRefresh", v.getVoucherNo()),
                    instanceId -> voucherMapper.update(Wrappers.<FinVoucher>lambdaUpdate().set(FinVoucher::getFlowInstanceId, instanceId).eq(FinVoucher::getId, id)));
        }
    }

    /** 凭证审批结束：通过 → 已审核（审核人为最后审批人）；拒绝、撤销 → 未审核 */
    @EventListener
    public void onFlowFinished(FlowFinishedEvent e) {
        FLOW.onFinished(e, (id, approved) -> StatusTransitions.tryChange(voucherMapper, FinVoucher::getId, id, FinVoucher::getStatus,
                VoucherStatus.APPROVING, approved ? VoucherStatus.AUDITED : VoucherStatus.DRAFT,
                w -> w.set(approved, FinVoucher::getAuditBy, SecurityUtils.getUserIdOrNull())
                        .set(approved, FinVoucher::getAuditTime, LocalDateTime.now())));
    }

    @Transactional
    public void unaudit(List<Long> ids) {
        transit(ids, VoucherStatus.AUDITED, VoucherStatus.DRAFT, "fin.error.onlyApprovedUnpostedVouchersUnapproved");
    }

    /**
     * 记账：已审核 → 已记账，不可撤销。红字凭证记账后，被冲销的凭证视为已更正，解除与来源单据的关联以便重新生成
     * （与业务单据联动的来源除外：撤销业务单据后重新登记）
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void post(List<Long> ids) {
        transit(ids, VoucherStatus.AUDITED, VoucherStatus.POSTED, "fin.error.onlyApprovedVouchersPosted");
        List<Long> originals = voucherMapper.selectByIds(ids).stream().map(FinVoucher::getReversalOf).filter(Objects::nonNull).toList();
        if (originals.isEmpty()) {
            return;
        }
        // 只有本期已抵销的原凭证解除关联。跨期红字不能充当已经撤回的后续月结。
        List<FinVoucher> corrected = voucherMapper.selectByIds(originals).stream().filter(this::isCorrected).toList();
        List<FinVoucher> detached = corrected.stream().filter(v -> !UNDELETABLE_SOURCES.contains(v.getSourceType())).toList();
        if (!detached.isEmpty()) {
            checkProjectWithdrawal(detached);
            unlink(detached.stream().map(FinVoucher::getId).toList());
        }
        corrected.stream().filter(v -> v.getSourceType() == VoucherSource.COST)
                .forEach(v -> eventPublisher.publishEvent(ProjectIssueValuation.cancel(v.getPeriod(), v.getId())));
    }

    /** 反结账：本期有效的结转损益凭证各生成一张红字凭证并记账，原凭证保留。须在期间恢复为未结账之后调用 */
    @Transactional
    public void reverseClosing(int period) {
        List<FinVoucher> closing = voucherMapper.selectList(Wrappers.<FinVoucher>lambdaQuery()
                .eq(FinVoucher::getPeriod, period).eq(FinVoucher::getSourceType, VoucherSource.CLOSE)
                .eq(FinVoucher::getReversed, 0).isNull(FinVoucher::getReversalOf).orderByAsc(FinVoucher::getVoucherSeq));
        for (FinVoucher v : closing) {
            insertReversal(v, v.getVoucherDate(), VoucherSource.CLOSE, VoucherStatus.POSTED);
        }
    }

    // ---------------------------------------------------------------- 供业务生成凭证使用

    /**
     * 业务生成凭证（未审核），合并同科目、同部门、同方向的分录
     *
     * @return 凭证 ID
     */
    @Transactional
    public Long createGenerated(LocalDate date, VoucherSource source, String sourceNo, List<VoucherLine> lines) {
        return insert(date, 0, merge(lines), source, sourceNo, VoucherStatus.DRAFT);
    }

    /** 生成并直接记账（结账时的结转损益凭证） */
    @Transactional
    public Long createPosted(LocalDate date, VoucherSource source, String sourceNo, List<VoucherLine> lines) {
        return insert(date, 0, merge(lines), source, sourceNo, VoucherStatus.POSTED);
    }

    String voucherNoOf(Long id) {
        FinVoucher v = id == null ? null : voucherMapper.selectById(id);
        return v == null ? null : v.getVoucherNo();
    }

    // ---------------------------------------------------------------- 内部

    private Long insert(LocalDate date, Integer attachments, List<VoucherLine> lines, VoucherSource source, String sourceNo,
                        VoucherStatus status) {
        List<FinVoucherEntry> entries = validate(lines);
        int period = periodOf(date);
        int seq = periodService.nextVoucherSeq(period);
        Long userId = SecurityUtils.getUserId();
        LocalDateTime now = LocalDateTime.now();
        FinVoucher v = new FinVoucher();
        v.setPeriod(period);
        v.setVoucherSeq(seq);
        v.setVoucherNo(voucherNo(seq));
        v.setVoucherDate(date);
        v.setSummary(lines.get(0).summary());
        v.setTotalDebit(total(entries, true));
        v.setTotalCredit(total(entries, false));
        v.setAttachmentCount(attachments == null ? 0 : attachments);
        v.setStatus(status);
        v.setSourceType(source);
        v.setSourceNo(sourceNo);
        v.setReversed(0);
        if (status == VoucherStatus.POSTED) {
            v.setAuditBy(userId);
            v.setAuditTime(now);
            v.setPostBy(userId);
            v.setPostTime(now);
        }
        voucherMapper.insert(v);
        saveEntries(v.getId(), entries);
        return v.getId();
    }

    /** 每条分录只填借方或贷方、科目为启用的末级科目、借贷平衡且合计大于 0 */
    private List<FinVoucherEntry> validate(List<VoucherLine> lines) {
        if (lines.size() < 2) {
            throw new BizException("fin.error.voucherNeedsLeastTwoEntries");
        }
        accountService.requireLeaves(lines.stream().map(VoucherLine::accountId).toList());
        List<FinVoucherEntry> entries = new ArrayList<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            VoucherLine l = lines.get(i);
            BigDecimal debit = Decimals.nz(l.debit());
            BigDecimal credit = Decimals.nz(l.credit());
            if ((debit.signum() == 0) == (credit.signum() == 0)) {
                throw new BizException("fin.error.entryEnterExactlyOneDebitCredit", i + 1);
            }
            FinVoucherEntry e = new FinVoucherEntry();
            e.setSeq(i + 1);
            e.setSummary(l.summary());
            e.setAccountId(l.accountId());
            e.setDeptId(l.deptId());
            e.setProjectId(l.projectId());
            e.setCustomerId(l.customerId());
            e.setSupplierId(l.supplierId());
            e.setMaterialId(l.materialId());
            e.setDebit(Decimals.money(debit));
            e.setCredit(Decimals.money(credit));
            entries.add(e);
        }
        BigDecimal debit = total(entries, true);
        BigDecimal credit = total(entries, false);
        if (debit.compareTo(credit) != 0) {
            throw new BizException("fin.error.debitsCreditsDoNotBalanceTotal", debit.toPlainString(), credit.toPlainString());
        }
        return entries;
    }

    /**
     * 手工凭证：科目上设置的辅助核算必填（业务生成的凭证按业务单据带出辅助核算，不校验）。
     * 科目没有设置的辅助核算也可以填写
     */
    private void checkAux(List<VoucherLine> lines) {
        Map<Long, FinAccount> accounts = accountService.requireLeaves(lines.stream().map(VoucherLine::accountId).toList());
        for (int i = 0; i < lines.size(); i++) {
            VoucherLine l = lines.get(i);
            FinAccount a = accounts.get(l.accountId());
            for (AuxItem item : AuxItem.parse(a.getAuxItems())) {
                if (!l.has(item)) {
                    throw new BizException("fin.error.entryAccountRequires", i + 1, a.getCode(), a.getName(), Messages.get(item.labelKey()));
                }
            }
        }
    }

    /** 合并同摘要、同科目、同辅助核算、同方向的分录，去掉金额为 0 的 */
    static List<VoucherLine> merge(List<VoucherLine> lines) {
        List<VoucherLine> merged = new ArrayList<>();
        for (VoucherLine l : lines) {
            if (l.isZero()) {
                continue;
            }
            boolean debit = l.debit().signum() > 0;
            int idx = -1;
            for (int i = 0; i < merged.size(); i++) {
                VoucherLine m = merged.get(i);
                if (m.summary().equals(l.summary()) && m.accountId().equals(l.accountId()) && m.sameAux(l)
                        && (m.debit().signum() > 0) == debit) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) {
                merged.add(l);
            } else {
                VoucherLine m = merged.get(idx);
                merged.set(idx, m.withAmounts(m.debit().add(l.debit()), m.credit().add(l.credit())));
            }
        }
        return merged;
    }

    private void transit(List<Long> ids, VoucherStatus from, VoucherStatus to, String error) {
        Long userId = SecurityUtils.getUserId();
        LocalDateTime now = LocalDateTime.now();
        for (Long id : sorted(ids)) {
            FinVoucher v = getWithStatus(id, from, error);
            periodService.checkOpen(v.getPeriod());
            // 不相容职务分离：制单人不能审核自己的凭证（超级管理员除外，便于单人体验）
            if (to == VoucherStatus.AUDITED && Objects.equals(v.getCreateBy(), userId)
                    && !SecurityUtils.getLoginUser().isAdmin() && !bizRules.bool(FinBizRules.VOUCHER_SELF_AUDIT)) {
                throw new BizException("fin.error.preparedVoucherCannotApproveYourself", v.getVoucherNo());
            }
            StatusTransitions.change(voucherMapper, FinVoucher::getId, id, FinVoucher::getStatus, from, to, update -> {
                update.set(FinVoucher::getUpdateTime, now);
                switch (to) {
                    case AUDITED -> update.set(FinVoucher::getAuditBy, userId).set(FinVoucher::getAuditTime, now);
                    case POSTED -> update.set(FinVoucher::getPostBy, userId).set(FinVoucher::getPostTime, now);
                    case DRAFT -> update.set(FinVoucher::getAuditBy, null).set(FinVoucher::getAuditTime, null);
                }
            }, "fin.error.statusVoucherHasChangedRefresh", v.getVoucherNo());
        }
    }

    private FinVoucher getWithStatus(Long id, VoucherStatus status) {
        return getWithStatus(id, status, status == VoucherStatus.DRAFT ? "fin.error.voucherNotUnapprovedStatus" : status == VoucherStatus.AUDITED ? "fin.error.voucherNotApprovedStatus" : "fin.error.voucherNotPostedStatus");
    }

    /** 锁定凭证后按最新的状态校验：修改、删除、审核、反审核、记账、冲销依次处理 */
    private FinVoucher getWithStatus(Long id, VoucherStatus status, String error) {
        FinVoucher v = voucherMapper.selectForUpdate(id);
        if (v == null) {
            throw new BizException("fin.error.voucherNotFound");
        }
        if (v.getStatus() != status) {
            // error 为消息键，按请求语言取消息后作为参数
            throw new BizException("fin.error.voucherStatusInvalid", v.getPeriod(), v.getVoucherNo(), Messages.get(error));
        }
        return v;
    }

    private static List<VoucherLine> toLines(List<VoucherEntryRequest> entries) {
        return entries.stream().map(e -> new VoucherLine(e.summary().trim(), e.accountId(), e.deptId(),
                Decimals.nz(e.debit()), Decimals.nz(e.credit()),
                e.projectId(), e.customerId(), e.supplierId(), e.materialId())).toList();
    }

    private void saveEntries(Long voucherId, List<FinVoucherEntry> entries) {
        entries.forEach(e -> e.setVoucherId(voucherId));
        entryMapper.insertBatch(entries);
    }

    private static BigDecimal total(List<FinVoucherEntry> entries, boolean debit) {
        return Decimals.sum(entries, debit ? FinVoucherEntry::getDebit : FinVoucherEntry::getCredit);
    }

    private static String voucherNo(int seq) {
        return WORD + "-" + String.format("%04d", seq);
    }
}
