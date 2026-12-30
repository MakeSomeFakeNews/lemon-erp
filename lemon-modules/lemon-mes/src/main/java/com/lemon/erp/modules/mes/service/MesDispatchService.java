package com.lemon.erp.modules.mes.service;

import org.springframework.transaction.annotation.Isolation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.message.MessageSender.Message;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.modules.mes.dto.DispatchCandidate;
import com.lemon.erp.modules.mes.dto.DispatchRequests;
import com.lemon.erp.modules.mes.dto.ReportRequest;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import com.lemon.erp.modules.mes.entity.MesEquipment;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.mapper.MesDispatchMapper;
import com.lemon.erp.modules.mes.mapper.MesEquipmentMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.model.DispatchStatus;
import com.lemon.erp.modules.mes.model.EquipmentStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 派工：把工序任务派给人员、班组（部门）或设备，可以拆开派给多人；报工时累计完成数量，达到派工数量为已完成。
 * <ul>
 *   <li>可派数量 = 工单数量 − 前序工序报废 − 本工序已报工 − 正在委外 − 其他未完成的派工</li>
 *   <li>派给人员的只有本人能看到，只派给班组的班组成员都能看到、谁做谁报；从任务报工不需要生产工单的数据权限</li>
 *   <li>不要求先派工：没有派工的工序照常报工；直接按工单报工时自动计入操作员对应的派工（{@link WoReportService}）</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class MesDispatchService {

    private static final int CANDIDATE_LIMIT = 200;
    private static final String MY_TASK_LINK = "/mes/my-task";

    private final MesDispatchMapper dispatchMapper;
    private final MesWoOpMapper woOpMapper;
    private final MesEquipmentMapper equipmentMapper;
    private final MesWorkOrderService workOrderService;
    private final WoReportService reportService;
    private final MesMoldService moldService;
    private final MessageSender messageSender;

    @DataPermission(table = "mes_work_order", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<MesDispatch> page(long current, long size, DispatchRequests.Query query) {
        Page<MesDispatch> page = Page.of(current, size);
        dispatchMapper.selectPageList(page, query, LocalDate.now());
        return PageResult.of(page);
    }

    @DataPermission(table = "mes_work_order", deptColumn = "dept_id", userColumn = "create_by")
    public List<DispatchCandidate> candidates(String keyword, Long workCenterId) {
        return dispatchMapper.selectCandidates(keyword, workCenterId, null, CANDIDATE_LIMIT);
    }

    /** 派工，一次可以派多道工序、同一工序拆给多人；通知被派的人员和班组成员 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void create(DispatchRequests.Save req) {
        // 先校验全部工单的数据权限，再按主键锁齐。锁内复核可执行状态并按工序合计本批数量。
        Set<Long> woIds = new TreeSet<>(req.items().stream().map(DispatchRequests.Line::woId).toList());
        woIds.forEach(workOrderService::getAccessible);
        workOrderService.lock(woIds);
        woIds.forEach(workOrderService::getExecutable);
        checkAssignees(req.items());
        Map<Long, DispatchCandidate> ops = dispatchMapper.selectCandidates(null, null,
                        req.items().stream().map(DispatchRequests.Line::opId).collect(Collectors.toSet()), CANDIDATE_LIMIT).stream()
                .collect(Collectors.toMap(DispatchCandidate::getOpId, Function.identity()));
        Map<Long, BigDecimal> total = new HashMap<>();
        for (DispatchRequests.Line line : req.items()) {
            DispatchCandidate op = ops.get(line.opId());
            if (op == null || !op.getWoId().equals(line.woId())) {
                throw new BizException("mes.error.operationDoesNotBelongWorkOrder");
            }
            checkAvailable(op, total.merge(line.opId(), line.qty(), BigDecimal::add), op.getAvailableQty());
        }
        List<MesDispatch> saved = new ArrayList<>();
        for (DispatchRequests.Line line : req.items()) {
            MesDispatch d = new MesDispatch();
            d.setWoId(line.woId());
            d.setOpId(line.opId());
            d.setUserId(line.userId());
            d.setDeptId(line.deptId());
            d.setEquipmentId(line.equipmentId());
            d.setQty(line.qty());
            d.setGoodQty(BigDecimal.ZERO);
            d.setScrapQty(BigDecimal.ZERO);
            d.setHours(BigDecimal.ZERO);
            d.setPlanDate(line.planDate());
            d.setShiftId(line.shiftId());
            d.setRemark(line.remark());
            d.setStatus(DispatchStatus.PENDING);
            d.setCreateBy(SecurityUtils.getUserId());
            dispatchMapper.insert(d);
            saved.add(d);
        }
        notifyAssignees(saved, ops);
    }

    /** 修改未完成的派工：改派、改数量（不少于已完成的）、改日期 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, DispatchRequests.Line req) {
        // 按派工记录的实际工单加锁，不按客户端传来的工单提前加锁。
        MesDispatch d = lockPending(id);
        if (!d.getWoId().equals(req.woId()) || !d.getOpId().equals(req.opId())) {
            throw new BizException("mes.error.operationDoesNotBelongWorkOrder");
        }
        checkAssignees(List.of(req));
        BigDecimal done = d.getGoodQty().add(d.getScrapQty());
        if (req.qty().compareTo(done) <= 0) {
            throw new BizException("mes.error.dispatchQtyLessThanDone", plain(done));
        }
        DispatchCandidate op = dispatchMapper.selectCandidates(null, null, List.of(d.getOpId()), 1).get(0);
        // 可派数量已扣除本单未完成的部分，加回后比较
        checkAvailable(op, req.qty().subtract(done), op.getAvailableQty().add(d.getRemainingQty()));
        dispatchMapper.update(Wrappers.<MesDispatch>lambdaUpdate()
                .set(MesDispatch::getUserId, req.userId()).set(MesDispatch::getDeptId, req.deptId())
                .set(MesDispatch::getEquipmentId, req.equipmentId()).set(MesDispatch::getQty, req.qty())
                .set(MesDispatch::getPlanDate, req.planDate()).set(MesDispatch::getShiftId, req.shiftId()).set(MesDispatch::getRemark, req.remark())
                .eq(MesDispatch::getId, id));
        if (!Objects.equals(d.getUserId(), req.userId()) || !Objects.equals(d.getDeptId(), req.deptId())) {
            d.setUserId(req.userId());
            d.setDeptId(req.deptId());
            d.setQty(req.qty());
            notifyAssignees(List.of(d), Map.of(op.getOpId(), op));
        }
    }

    /** 取消派工：还没有报工的删除，已部分完成的保留记录，剩余数量可以重新派 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancel(Long id) {
        MesDispatch d = lockPending(id);
        if (d.getGoodQty().signum() == 0 && d.getScrapQty().signum() == 0 && d.getHours().signum() == 0) {
            dispatchMapper.deleteById(id);
        } else {
            dispatchMapper.update(Wrappers.<MesDispatch>lambdaUpdate().set(MesDispatch::getStatus, DispatchStatus.CLOSED).eq(MesDispatch::getId, id));
        }
    }

    // ---------------------------------------------------------------- 我的任务

    public PageResult<MesDispatch> mine(long current, long size, boolean done, String keyword) {
        LoginUser user = SecurityUtils.getLoginUser();
        Page<MesDispatch> page = Page.of(current, size);
        dispatchMapper.selectMine(page, user.userId(), user.deptId(), done, keyword, LocalDate.now());
        return PageResult.of(page);
    }

    /** 派给自己的任务，带工序现在可报工的数量和工单领用的模具 */
    public MesDispatch myTask(Long id) {
        MesDispatch d = requireMine(id);
        List<MesWoOp> ops = woOpMapper.selectByWo(d.getWoId());
        WoOpQty.fillReportable(d.getWoQty(), ops);
        ops.stream().filter(o -> o.getId().equals(d.getOpId())).findFirst().ifPresent(o -> {
            d.setReportableQty(o.getReportableQty());
            d.setFirstArticlePending(o.getFirstArticlePending());
        });
        d.setMolds(moldService.byWorkOrder(d.getWoId()));
        return d;
    }

    /** 从任务报工，操作员为本人；可以多于派工数量，工序的数量限制与按工单报工相同 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void report(Long id, DispatchRequests.Report req) {
        // 先锁定工单再读取：等待期间可能已改派、取消
        workOrderService.lock(List.of(requireMine(id).getWoId()));
        MesDispatch d = requireMine(id);
        if (d.getStatus() != DispatchStatus.PENDING) {
            throw new BizException("mes.error.dispatchEnded");
        }
        reportService.reportDispatch(d, new ReportRequest(d.getOpId(), req.reportDate(), req.goodQty(), req.scrapQty(), req.hours(), req.remark(),
                SecurityUtils.getUserId(), req.equipmentId(), req.moldId(), req.shiftId()));
    }

    // ---------------------------------------------------------------- 内部

    private MesDispatch requireMine(Long id) {
        LoginUser user = SecurityUtils.getLoginUser();
        MesDispatch d = dispatchMapper.selectDetail(id, LocalDate.now());
        boolean mine = d != null && (d.getUserId() != null ? d.getUserId().equals(user.userId())
                : d.getDeptId() != null && d.getDeptId().equals(user.deptId()));
        if (!mine) {
            throw new BizException("mes.error.dispatchDoesNotExist");
        }
        return d;
    }

    private MesDispatch lockPending(Long id) {
        MesDispatch d = dispatchMapper.selectById(id);
        if (d == null) {
            throw new BizException("mes.error.dispatchDoesNotExist");
        }
        workOrderService.lock(List.of(d.getWoId()));
        workOrderService.getExecutable(d.getWoId());
        MesDispatch current = dispatchMapper.selectForUpdate(id);
        if (current == null || current.getStatus() != DispatchStatus.PENDING) {
            throw new BizException("mes.error.dispatchEnded");
        }
        return current;
    }

    private void checkAvailable(DispatchCandidate op, BigDecimal qty, BigDecimal available) {
        if (qty.compareTo(available) > 0) {
            throw new BizException("mes.error.dispatchExceedsAvailable", op.getWoNo(), op.getOpSeq(), op.getOpName(), plain(available.max(BigDecimal.ZERO)));
        }
    }

    private void checkAssignees(List<DispatchRequests.Line> lines) {
        Set<Long> users = new HashSet<>();
        Set<Long> equipments = new HashSet<>();
        for (DispatchRequests.Line l : lines) {
            if (l.userId() == null && l.deptId() == null && l.equipmentId() == null) {
                throw new BizException("mes.error.dispatchAssigneeRequired");
            }
            if (l.userId() != null) {
                users.add(l.userId());
            }
            if (l.equipmentId() != null) {
                equipments.add(l.equipmentId());
            }
        }
        if (!users.isEmpty() && dispatchMapper.selectActiveUsers(users, null).size() < users.size()) {
            throw new BizException("mes.error.dispatchUserInvalid");
        }
        if (!equipments.isEmpty()) {
            List<MesEquipment> found = equipmentMapper.selectByIds(equipments);
            if (found.size() < equipments.size() || found.stream().anyMatch(e -> e.getStatus() == EquipmentStatus.SCRAPPED)) {
                throw new BizException("mes.error.equipmentDoesNotExistHasScrapped");
            }
        }
    }

    /** 每个人合并为一条消息；只派给设备的没有人可以通知 */
    private void notifyAssignees(List<MesDispatch> list, Map<Long, DispatchCandidate> ops) {
        Map<Long, List<MesDispatch>> byUser = new HashMap<>();
        Map<Long, List<Long>> members = new HashMap<>();
        for (MesDispatch d : list) {
            List<Long> users = d.getUserId() != null ? List.of(d.getUserId()) : d.getDeptId() == null ? List.of()
                    : members.computeIfAbsent(d.getDeptId(), k -> dispatchMapper.selectActiveUsers(null, List.of(k)));
            users.forEach(u -> byUser.computeIfAbsent(u, k -> new ArrayList<>()).add(d));
        }
        byUser.remove(SecurityUtils.getUserId());
        byUser.forEach((userId, tasks) -> {
            DispatchCandidate op = ops.get(tasks.get(0).getOpId());
            String first = op.getWoNo() + " " + op.getOpName() + " " + plain(tasks.get(0).getQty()) + (op.getUnit() == null ? "" : " " + op.getUnit());
            messageSender.send(List.of(userId), Message.of(MessageCategory.REMIND, "新的生产任务", // i18n-ignore
                    tasks.size() == 1 ? first : first + " 等 " + tasks.size() + " 项", MY_TASK_LINK)); // i18n-ignore
        });
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
