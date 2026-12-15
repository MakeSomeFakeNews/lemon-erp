package com.lemon.erp.modules.scm.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.dict.DictLookup;
import com.lemon.erp.framework.org.UserLookup;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermissionContext;
import com.lemon.erp.framework.security.datascope.DataPermissionRule;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.ActionRequest;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.IssueQuery;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.NoteRequest;
import com.lemon.erp.modules.scm.entity.ScmDocNote;
import com.lemon.erp.modules.scm.entity.ScmDocNoteLog;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.mapper.ScmDocNoteLogMapper;
import com.lemon.erp.modules.scm.mapper.ScmDocNoteMapper;
import com.lemon.erp.modules.scm.model.DocIssueAction;
import com.lemon.erp.modules.scm.model.DocIssueMine;
import com.lemon.erp.modules.scm.model.DocIssueStatus;
import com.lemon.erp.modules.scm.model.DocNoteTarget;
import com.lemon.erp.modules.scm.model.DocNoteTarget.Subject;
import com.lemon.erp.modules.scm.model.HoldShipmentControl;
import com.lemon.erp.modules.scm.model.OrderDeletedEvent;
import com.lemon.erp.modules.scm.model.OrderKind;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 单据备注与待处理事项（issue #160）：
 * <ul>
 *     <li>在任何状态的单据（含已审核、已完成、已关闭）或客户上追加备注，可关联到明细商品；只写 scm_doc_note，
 *     不改变单据的金额、数量、库存、审核状态，不记录单据的变更历史、不触发重新审批</li>
 *     <li>查看备注与查看单据相同（单据的查看权限 + 数据权限），追加需要 scm:docNote:add；本人登记的普通备注、
 *     还没有开始处理（待处理）的事项可以由本人修改、删除，开始处理后只能通过处理记录、完成、取消改变，保留完整历史</li>
 *     <li>标记了事项类型（业务字典 scm_doc_issue_type，租户可扩展）的备注是待处理事项：待处理 → 处理中 → 已完成 / 已取消，
 *     可重新打开；处理需要 scm:docIssue:handle，每一步记录在 scm_doc_note_log</li>
 *     <li>待处理事项列表、客户资料、往来对账单按单据的数据权限（单据的制单部门 / 制单人快照）查看，「我负责的 / 我登记的」不受限制</li>
 *     <li>暂缓发货：客户或订单上有未完成的「暂缓发货」事项时，按业务参数 scm.holdShipment.control 提示或禁止销售出库</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class ScmDocNoteService {

    /** 事项类型字典 */
    public static final String ISSUE_TYPE_DICT = "scm_doc_issue_type";
    /** 事项类型「暂缓发货」（内置取值）：控制销售出库 */
    public static final String HOLD_SHIPMENT = "HOLD_SHIPMENT";
    /** 备注按所在单据的数据权限查看：单据的制单部门、制单人快照 */
    public static final DataPermissionRule NOTE_RULE = new DataPermissionRule("scm_doc_note", "doc_dept_id", "doc_user_id");
    /** 往来对账单一次最多查询的单据数 */
    private static final int MAX_DOC_NOS = 500;

    private final ScmDocNoteMapper noteMapper;
    private final ScmDocNoteLogMapper logMapper;
    private final List<DocNoteTargetProvider> providers;
    private final PermissionService permissionService;
    private final DictLookup dictLookup;
    private final UserLookup userLookup;
    private final BizRules bizRules;

    private volatile Map<String, DocNoteTarget> targets;

    // ---------------------------------------------------------------- 单据上的备注

    /** 单据（或客户）上的全部备注，新的在前；查看权限与单据相同 */
    public List<ScmDocNote> list(String bizType, Long bizId) {
        access(target(bizType), bizId);
        List<ScmDocNote> notes = noteMapper.selectByBiz(bizType, bizId);
        notes.forEach(this::markEditable);
        return notes;
    }

    /**
     * 追加备注：填写事项类型时登记为待处理事项
     *
     * @return 新备注 ID
     */
    @Transactional
    public Long create(String bizType, Long bizId, NoteRequest req) {
        DocNoteTarget target = target(bizType);
        Subject subject = access(target, bizId);
        ScmDocNote n = new ScmDocNote();
        n.setBizType(bizType);
        n.setBizId(bizId);
        fillSubject(n, subject);
        fillContent(n, target, bizId, req);
        if (n.getIssueType() != null) {
            n.setStatus(DocIssueStatus.OPEN);
        }
        noteMapper.insert(n);
        if (n.getIssueType() != null) {
            log(n.getId(), DocIssueAction.CREATE, null, n.getAssigneeId());
        }
        return n.getId();
    }

    /**
     * 修改本人登记的备注：普通备注，或还没有开始处理（待处理）的事项；可以把普通备注标记为事项、把待处理的事项改回普通备注
     */
    @Transactional
    public void update(Long id, NoteRequest req) {
        ScmDocNote old = requireOwn(id);
        DocNoteTarget target = target(old.getBizType());
        Subject subject = access(target, old.getBizId());
        ScmDocNote n = new ScmDocNote();
        fillSubject(n, subject);
        fillContent(n, target, old.getBizId(), req);
        boolean wasIssue = old.getIssueType() != null;
        boolean isIssue = n.getIssueType() != null;
        DocIssueStatus status = isIssue ? DocIssueStatus.OPEN : null;
        // 按原状态条件更新：处理人同时开始处理时本次修改失败
        int updated = noteMapper.update(Wrappers.<ScmDocNote>lambdaUpdate()
                .set(ScmDocNote::getDocNo, n.getDocNo())
                .set(ScmDocNote::getCustomerId, n.getCustomerId())
                .set(ScmDocNote::getSupplierId, n.getSupplierId())
                .set(ScmDocNote::getOrderId, n.getOrderId())
                .set(ScmDocNote::getLineId, n.getLineId())
                .set(ScmDocNote::getMaterialId, n.getMaterialId())
                .set(ScmDocNote::getContent, n.getContent())
                .set(ScmDocNote::getIssueType, n.getIssueType())
                .set(ScmDocNote::getStatus, status)
                .set(ScmDocNote::getAssigneeId, n.getAssigneeId())
                .set(ScmDocNote::getUpdateTime, LocalDateTime.now())
                .eq(ScmDocNote::getId, id)
                .and(w -> {
                    if (wasIssue) {
                        w.eq(ScmDocNote::getStatus, DocIssueStatus.OPEN);
                    } else {
                        w.isNull(ScmDocNote::getStatus);
                    }
                }));
        if (updated == 0) {
            throw new BizException("scm.error.docNoteChanged");
        }
        if (isIssue && !wasIssue) {
            log(id, DocIssueAction.CREATE, null, n.getAssigneeId());
        } else if (!isIssue && wasIssue) {
            logMapper.delete(Wrappers.<ScmDocNoteLog>lambdaQuery().eq(ScmDocNoteLog::getNoteId, id));
        } else if (isIssue && n.getAssigneeId() != null && !Objects.equals(n.getAssigneeId(), old.getAssigneeId())) {
            log(id, DocIssueAction.ASSIGN, null, n.getAssigneeId());
        }
    }

    /** 删除本人登记的普通备注或待处理的事项（误录），开始处理后不能删除，只能取消 */
    @Transactional
    public void delete(Long id) {
        ScmDocNote old = requireOwn(id);
        access(target(old.getBizType()), old.getBizId());
        int deleted = noteMapper.delete(Wrappers.<ScmDocNote>lambdaQuery().eq(ScmDocNote::getId, id)
                .and(w -> w.isNull(ScmDocNote::getStatus).or().eq(ScmDocNote::getStatus, DocIssueStatus.OPEN)));
        if (deleted == 0) {
            throw new BizException("scm.error.docNoteChanged");
        }
        logMapper.delete(Wrappers.<ScmDocNoteLog>lambdaQuery().eq(ScmDocNoteLog::getNoteId, id));
    }

    /** 备注详情（含客户 / 供应商名称） */
    public ScmDocNote detail(Long id) {
        ScmDocNote n = noteMapper.selectDetail(id);
        if (n == null) {
            throw new BizException("scm.error.docNoteDoesNotExist");
        }
        checkVisible(n);
        markEditable(n);
        return n;
    }

    /** 事项的处理记录 */
    public List<ScmDocNoteLog> logs(Long id) {
        checkVisible(get(id));
        return logMapper.selectByNote(id);
    }

    /** 单据被删除（草稿订单、报价）时删除其备注和处理记录 */
    @Transactional
    public void deleteByBiz(String bizType, Collection<Long> bizIds) {
        if (bizIds == null || bizIds.isEmpty()) {
            return;
        }
        List<Long> ids = noteMapper.selectList(Wrappers.<ScmDocNote>lambdaQuery().select(ScmDocNote::getId)
                .eq(ScmDocNote::getBizType, bizType).in(ScmDocNote::getBizId, bizIds)).stream().map(ScmDocNote::getId).toList();
        if (!ids.isEmpty()) {
            logMapper.delete(Wrappers.<ScmDocNoteLog>lambdaQuery().in(ScmDocNoteLog::getNoteId, ids));
            noteMapper.deleteByIds(ids);
        }
    }

    /** 草稿订单删除时一并删除订单上的备注（同一事务中同步发布） */
    @EventListener
    public void onOrderDeleted(OrderDeletedEvent e) {
        deleteByBiz(e.kind() == OrderKind.SALES ? ScmDocNoteTargets.SALES_ORDER : ScmDocNoteTargets.PURCHASE_ORDER, e.orderIds());
    }

    // ---------------------------------------------------------------- 事项处理

    /** 指派负责人 */
    @Transactional
    public void assign(Long id, ActionRequest req) {
        ScmDocNote n = requireActiveIssue(id);
        if (req == null || req.assigneeId() == null) {
            throw new BizException("scm.error.docIssueSelectAssignee");
        }
        userLookup.requireActive(req.assigneeId(), "scm.error.docIssueAssigneeInvalid");
        noteMapper.update(Wrappers.<ScmDocNote>lambdaUpdate().set(ScmDocNote::getAssigneeId, req.assigneeId())
                .set(ScmDocNote::getUpdateTime, LocalDateTime.now()).eq(ScmDocNote::getId, n.getId()));
        log(id, DocIssueAction.ASSIGN, content(req), req.assigneeId());
    }

    /** 添加处理记录：待处理变为处理中，没有负责人时由处理人负责 */
    @Transactional
    public void process(Long id, ActionRequest req) {
        ScmDocNote n = requireActiveIssue(id);
        String content = requireContent(req, "scm.error.docIssueEnterProcess");
        if (n.getStatus() == DocIssueStatus.OPEN) {
            StatusTransitions.change(noteMapper, ScmDocNote::getId, id, ScmDocNote::getStatus, DocIssueStatus.OPEN, DocIssueStatus.PROCESSING,
                    w -> w.set(n.getAssigneeId() == null, ScmDocNote::getAssigneeId, SecurityUtils.getUserId())
                            .set(ScmDocNote::getUpdateTime, LocalDateTime.now()),
                    "scm.error.docNoteChanged");
        }
        log(id, DocIssueAction.PROCESS, content, null);
    }

    /** 完成（处理结果选填） */
    @Transactional
    public void finish(Long id, ActionRequest req) {
        requireActiveIssue(id);
        StatusTransitions.changeFromAny(noteMapper, ScmDocNote::getId, id, ScmDocNote::getStatus, DocIssueStatus.ACTIVE, DocIssueStatus.DONE,
                "scm.error.docNoteChanged");
        stamp(id);
        log(id, DocIssueAction.FINISH, content(req), null);
    }

    /** 取消（误登记、客户撤回等），需要填写原因 */
    @Transactional
    public void cancel(Long id, ActionRequest req) {
        requireActiveIssue(id);
        String content = requireContent(req, "scm.error.docIssueEnterReason");
        StatusTransitions.changeFromAny(noteMapper, ScmDocNote::getId, id, ScmDocNote::getStatus, DocIssueStatus.ACTIVE,
                DocIssueStatus.CANCELLED, "scm.error.docNoteChanged");
        stamp(id);
        log(id, DocIssueAction.CANCEL, content, null);
    }

    /** 重新打开已完成、已取消的事项（回到处理中），需要填写原因 */
    @Transactional
    public void reopen(Long id, ActionRequest req) {
        ScmDocNote n = requireIssue(id);
        if (n.getStatus().isActive()) {
            throw new BizException("scm.error.docIssueNotFinished");
        }
        String content = requireContent(req, "scm.error.docIssueEnterReason");
        if (!StatusTransitions.tryChangeFromAny(noteMapper, ScmDocNote::getId, id, ScmDocNote::getStatus,
                List.of(DocIssueStatus.DONE, DocIssueStatus.CANCELLED), DocIssueStatus.PROCESSING,
                w -> w.set(ScmDocNote::getFinishTime, null).set(ScmDocNote::getUpdateTime, LocalDateTime.now()))) {
            throw new BizException("scm.error.docNoteChanged");
        }
        log(id, DocIssueAction.REOPEN, content, null);
    }

    // ---------------------------------------------------------------- 查询

    /**
     * 待处理事项列表：按单据的数据权限；「我负责的 / 我登记的」只按负责人 / 登记人过滤
     */
    public PageResult<ScmDocNote> page(long current, long size, IssueQuery q) {
        IssueQuery query = q == null ? new IssueQuery(null, null, null, null, null, null, null, null) : q;
        Page<ScmDocNote> page = Page.of(current, size);
        Long userId = SecurityUtils.getUserId();
        if (query.mine() == DocIssueMine.ASSIGNED) {
            noteMapper.selectIssuePage(page, query, userId, null);
        } else if (query.mine() == DocIssueMine.CREATED) {
            noteMapper.selectIssuePage(page, query, null, userId);
        } else {
            DataPermissionContext.execute(NOTE_RULE, () -> noteMapper.selectIssuePage(page, query, null, null));
        }
        page.getRecords().forEach(this::markEditable);
        return PageResult.of(page);
    }

    /**
     * 往来对账单中出入库单相关的备注和事项（按单据的数据权限），按出入库单号分组；不影响对账单的金额
     *
     * @param customer true 客户（应收），false 供应商（应付）
     */
    public Map<String, List<ScmDocNote>> forTradeDocs(boolean customer, Long partnerId, Collection<String> docNos) {
        if (partnerId == null || docNos == null || docNos.isEmpty()) {
            return Map.of();
        }
        List<String> nos = docNos.stream().filter(StringUtils::hasText).distinct().toList();
        if (nos.isEmpty()) {
            return Map.of();
        }
        if (nos.size() > MAX_DOC_NOS) {
            throw new BizException("scm.error.docNoteTooManyDocs", MAX_DOC_NOS);
        }
        return DataPermissionContext.execute(NOTE_RULE, () -> noteMapper.selectForTradeDocs(customer, partnerId, nos)).stream()
                .collect(Collectors.groupingBy(ScmDocNote::getRefNo, LinkedHashMap::new, Collectors.toList()));
    }

    // ---------------------------------------------------------------- 暂缓发货

    /** 业务参数：暂缓发货的控制方式 */
    public HoldShipmentControl holdControl() {
        return bizRules.option(ScmBizRules.HOLD_SHIPMENT_CONTROL, HoldShipmentControl.class);
    }

    /** 客户（及订单）上未完成的暂缓发货事项，不按数据权限过滤（出库人不一定能看到订单） */
    public List<ScmDocNote> holds(Long customerId, Long orderId) {
        if (customerId == null) {
            return List.of();
        }
        return noteMapper.selectActiveIssues(HOLD_SHIPMENT, customerId, orderId);
    }

    /**
     * 销售出库前检查：控制方式为「禁止出库」且客户或订单有未完成的暂缓发货事项时拒绝（「提示」由出库页面提示）
     */
    public void checkBeforeShipment(ScmOrder order) {
        if (holdControl() != HoldShipmentControl.BLOCK) {
            return;
        }
        List<ScmDocNote> holds = holds(order.getPartnerId(), order.getId());
        if (!holds.isEmpty()) {
            ScmDocNote h = holds.get(0);
            throw new BizException("scm.error.holdShipment", order.getOrderNo(), h.getDocNo(), h.getContent());
        }
    }

    /** 首页待办：我负责的、我登记的未完成事项数 */
    public Map<String, Object> todoCounts(Long userId) {
        return noteMapper.selectTodoCounts(userId);
    }

    // ---------------------------------------------------------------- 内部

    private Map<String, DocNoteTarget> targetMap() {
        if (targets == null) {
            Map<String, DocNoteTarget> map = new LinkedHashMap<>();
            providers.forEach(p -> p.targets().forEach(t -> map.put(t.code(), t)));
            targets = map;
        }
        return targets;
    }

    /** 支持备注的业务类型（登记顺序） */
    public List<DocNoteTarget> targets() {
        return List.copyOf(targetMap().values());
    }

    private DocNoteTarget target(String code) {
        DocNoteTarget t = code == null ? null : targetMap().get(code);
        if (t == null) {
            throw new BizException("scm.error.docNoteUnsupportedType");
        }
        return t;
    }

    /** 查看权限 + 数据权限，返回单据信息 */
    private Subject access(DocNoteTarget t, Long bizId) {
        if (bizId == null) {
            throw new BizException("scm.error.docNoteUnsupportedType");
        }
        if (Arrays.stream(t.viewPerm().split(",")).map(String::trim).noneMatch(permissionService::hasPerm)) {
            throw new BizException("scm.error.docNoteNoPermission", Messages.get(t.labelKey()));
        }
        Subject s = t.rule() == null ? t.loader().apply(bizId) : DataScopes.load(t.rule(), () -> t.loader().apply(bizId));
        if (s == null) {
            throw new BizException("scm.error.docNoteRecordNotFound", Messages.get(t.labelKey()));
        }
        return s;
    }

    /**
     * 能否看到这条备注：能看到所在单据；或有待处理事项列表权限且在单据的数据权限内；或是负责人、登记人
     */
    private void checkVisible(ScmDocNote n) {
        Long me = SecurityUtils.getUserId();
        if (Objects.equals(n.getAssigneeId(), me) || Objects.equals(n.getCreateBy(), me)) {
            return;
        }
        if (permissionService.hasPerm("scm:docIssue:list")
                && DataScopes.load(NOTE_RULE, () -> noteMapper.selectById(n.getId())) != null) {
            return;
        }
        access(target(n.getBizType()), n.getBizId());
    }

    private void fillSubject(ScmDocNote n, Subject s) {
        n.setDocNo(s.docNo());
        n.setCustomerId(s.customerId());
        n.setSupplierId(s.supplierId());
        n.setOrderId(s.orderId());
        // 客户本身的事项没有制单人：按登记人的部门 / 本人查看
        n.setDocDeptId(s.deptId() != null || s.userId() != null ? s.deptId() : SecurityUtils.getLoginUser().deptId());
        n.setDocUserId(s.userId() != null ? s.userId() : SecurityUtils.getUserId());
    }

    private void fillContent(ScmDocNote n, DocNoteTarget target, Long bizId, NoteRequest req) {
        if (req.lineId() != null) {
            Long materialId = target.lines() == null ? null : target.lines().apply(bizId, req.lineId());
            if (materialId == null) {
                throw new BizException("scm.error.docNoteLineNotInDoc", n.getDocNo());
            }
            n.setLineId(req.lineId());
            n.setMaterialId(materialId);
        }
        n.setContent(req.content().trim());
        String type = StringUtils.hasText(req.issueType()) ? req.issueType().trim() : null;
        if (type != null) {
            dictLookup.check(ISSUE_TYPE_DICT, type, "scm.label.docIssueType");
            if (req.assigneeId() != null) {
                userLookup.requireActive(req.assigneeId(), "scm.error.docIssueAssigneeInvalid");
            }
            n.setAssigneeId(req.assigneeId());
        }
        n.setIssueType(type);
    }

    private ScmDocNote get(Long id) {
        ScmDocNote n = noteMapper.selectById(id);
        if (n == null) {
            throw new BizException("scm.error.docNoteDoesNotExist");
        }
        return n;
    }

    /** 本人登记、且还没有开始处理的备注 */
    private ScmDocNote requireOwn(Long id) {
        ScmDocNote n = get(id);
        if (!Objects.equals(n.getCreateBy(), SecurityUtils.getUserId())) {
            throw new BizException("scm.error.docNoteNotOwn");
        }
        if (n.getStatus() != null && n.getStatus() != DocIssueStatus.OPEN) {
            throw new BizException("scm.error.docIssueAlreadyProcessed");
        }
        return n;
    }

    private ScmDocNote requireIssue(Long id) {
        ScmDocNote n = get(id);
        if (n.getIssueType() == null || n.getStatus() == null) {
            throw new BizException("scm.error.docNoteNotIssue");
        }
        checkVisible(n);
        return n;
    }

    private ScmDocNote requireActiveIssue(Long id) {
        ScmDocNote n = requireIssue(id);
        if (!n.getStatus().isActive()) {
            throw new BizException("scm.error.docIssueAlreadyFinished");
        }
        return n;
    }

    private void markEditable(ScmDocNote n) {
        n.setEditable(Objects.equals(n.getCreateBy(), SecurityUtils.getUserId())
                && (n.getStatus() == null || n.getStatus() == DocIssueStatus.OPEN)
                && permissionService.hasPerm("scm:docNote:add"));
    }

    private void stamp(Long id) {
        noteMapper.update(Wrappers.<ScmDocNote>lambdaUpdate().set(ScmDocNote::getFinishTime, LocalDateTime.now())
                .set(ScmDocNote::getUpdateTime, LocalDateTime.now()).eq(ScmDocNote::getId, id));
    }

    private void log(Long noteId, DocIssueAction action, String content, Long assigneeId) {
        ScmDocNoteLog l = new ScmDocNoteLog();
        l.setNoteId(noteId);
        l.setAction(action);
        l.setContent(content);
        l.setUserId(SecurityUtils.getUserId());
        l.setAssigneeId(assigneeId);
        logMapper.insert(l);
    }

    private static String content(ActionRequest req) {
        return req == null || !StringUtils.hasText(req.content()) ? null : req.content().trim();
    }

    private static String requireContent(ActionRequest req, String messageKey) {
        String c = content(req);
        if (c == null) {
            throw new BizException(messageKey);
        }
        return c;
    }
}
