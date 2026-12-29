package com.lemon.erp.modules.mes.service;

import org.springframework.transaction.annotation.Isolation;
import java.util.Objects;
import java.util.Collection;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.Queries;
import com.lemon.erp.framework.data.Sort;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.framework.data.Sorts;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.security.LoginUser;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.framework.security.datascope.DataScopes;
import com.lemon.erp.modules.mes.dto.WoCloseCostView;
import com.lemon.erp.modules.mes.dto.WorkOrderQuery;
import com.lemon.erp.modules.mes.dto.WorkOrderRequest;
import com.lemon.erp.modules.mes.entity.MesBom;
import com.lemon.erp.modules.mes.entity.MesPlan;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.entity.QmsNcrLine;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.mapper.MesPlanMapper;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrLineMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.PlanStatus;
import com.lemon.erp.modules.mes.model.WorkOrderClosedEvent;
import com.lemon.erp.modules.mes.model.WorkOrderCompletedEvent;
import com.lemon.erp.modules.mes.model.WorkOrderSource;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.mes.model.WorkOrderType;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsWarehouse;
import com.lemon.erp.modules.wms.service.DocNoService;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import com.lemon.erp.modules.wms.service.WmsStockDocService;
import com.lemon.erp.modules.wms.service.WmsWarehouseService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.Set;

import static com.lemon.erp.modules.mes.model.MesConstants.WO_RULE;

/**
 * 生产工单：草稿 → 下达 → 生产中 → 已完工（完工入库满数量，或 完工 + 报工报废 达到工单数量），未完工的可以关闭。
 * 保存时按 BOM 生成用料（需求数量 = 工单数量 × 用量 × (1 + 损耗率)，虚拟件展开为子件）和工序（工艺路线），之后修改 BOM 不影响已有工单；
 * 领料、退料、完工入库见 {@link MesWoDocService}，报工见 {@link WoReportService}，改量、拆分见 {@link WoChangeService}，
 * 用料和工序行的生成见 {@link WoLineService}
 */
@Service
@RequiredArgsConstructor
public class MesWorkOrderService {

    private final MesWorkOrderMapper workOrderMapper;
    private final ReworkAllocation reworkAllocation;
    private final MesInspectionMapper inspectionMapper;
    private final QmsNcrMapper ncrMapper;
    private final QmsNcrLineMapper ncrLineMapper;
    private final BizPeriodGuard periodGuard;
    private final MesPlanMapper planMapper;
    private final WoLineService lineService;
    private final MesBomService bomService;
    private final WmsMaterialService materialService;
    private final WmsWarehouseService warehouseService;
    private final DocNoService docNoService;
    private final ApplicationEventPublisher eventPublisher;
    private final MesStockCosts stockCosts;
    private final PermissionService permissionService;

    /** 工单列表可排序的列（issue #160），与前端列的 sortField 一致 */
    public static final Sorts.Fields SORT_FIELDS = Sorts.fields("woNo", "product", "planStart", "status", "warehouseName", "createByName", "createTime");

    /** sort 为列头排序（字段见 {@link #SORT_FIELDS}），为空时按新建顺序倒序 */
    @DataPermission(table = "mes_work_order", deptColumn = "dept_id", userColumn = "create_by")
    public PageResult<MesWorkOrder> page(long current, long size, WorkOrderQuery query, SortParam sort) {
        Sort order = SORT_FIELDS.resolve(sort);
        Page<MesWorkOrder> page = Page.of(current, size);
        workOrderMapper.selectPageList(page, query, order);
        if (!costVisible()) {
            page.getRecords().forEach(MesWorkOrderService::hideCost);
        }
        return PageResult.of(page);
    }

    public MesWorkOrder detail(Long id) {
        getAccessible(id);
        MesWorkOrder wo = workOrderMapper.selectDetail(id);
        if (!costVisible()) {
            hideCost(wo);
        }
        wo.setMaterials(lineService.materials(id));
        List<MesWoOp> ops = lineService.ops(id);
        WoOpQty.fillReportable(wo.getQty(), ops);
        wo.setOps(ops);
        return wo;
    }

    @Transactional
    public Long create(WorkOrderRequest req) {
        return createDraft(req, WorkOrderSource.MANUAL, null);
    }

    /**
     * 新建草稿工单，MRP 下达、生产计划转工单时也调用
     *
     * @param source 工单来源
     */
    @Transactional
    public Long createDraft(WorkOrderRequest req, WorkOrderSource source, Long planId) {
        return insertDraft(req, source, planId, WorkOrderType.NORMAL, null);
    }

    /** 拆分保留工单类型和工艺版本，来源指向母单，可继续追溯到原返工来源 */
    Long createSplit(WorkOrderRequest req, MesWorkOrder parent) {
        return insertDraft(req, WorkOrderSource.SPLIT, parent.getPlanId(), parent.getWoType(), parent);
    }

    private Long insertDraft(WorkOrderRequest req, WorkOrderSource source, Long planId, WorkOrderType type, MesWorkOrder parent) {
        MesBom bom = resolveBom(req);
        LoginUser user = SecurityUtils.getLoginUser();
        MesWorkOrder wo = new MesWorkOrder();
        wo.setWoNo(docNoService.next(type == WorkOrderType.REWORK ? MesDocNos.REWORK_ORDER : MesDocNos.WORK_ORDER));
        wo.setWoType(type);
        wo.setSourceWoId(parent == null ? null : parent.getId());
        wo.setMaterialId(req.materialId());
        wo.setBomId(bom.getId());
        wo.setQty(req.qty());
        wo.setPlanStart(req.planStart());
        wo.setPlanEnd(req.planEnd());
        wo.setWarehouseId(req.warehouseId());
        wo.setStatus(WorkOrderStatus.DRAFT);
        wo.setFinishedQty(BigDecimal.ZERO);
        wo.setScrapQty(BigDecimal.ZERO);
        wo.setSource(source);
        wo.setPlanId(planId);
        wo.setRemark(req.remark());
        Long workshop = lineService.productionDept(bom);
        wo.setDeptId(workshop != null ? workshop : parent != null ? parent.getDeptId() : user.deptId());
        wo.setCreateBy(user.userId());
        workOrderMapper.insert(wo);
        generateLines(wo, bom, req.qty());
        return wo.getId();
    }

    /** 返工只取 BOM 工序，始终领用待返工的产品本身。新建、改量、拆分、工程变更共用 */
    private void generateLines(MesWorkOrder wo, MesBom bom, BigDecimal qty) {
        if (wo.getWoType() == WorkOrderType.REWORK) {
            lineService.generateRework(wo.getId(), bom.getMaterialId(), qty, bom);
        } else {
            lineService.generate(wo.getId(), bom, qty);
        }
    }

    /** 修改草稿，按（新的）BOM 重新生成用料和工序 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void update(Long id, WorkOrderRequest req) {
        Set<Long> roots = reworkAllocation.lock(List.of(id));
        MesWorkOrder wo = getDraft(id);
        if (req.qty().compareTo(wo.getQty()) < 0) {
            reworkAllocation.check(roots, Map.of(id, req.qty()), true);
        }
        // 旧版从返工单拆出的普通草稿，保存为返工产品时恢复返工类型和用料，重新计入处置的返工数量
        boolean restored = reworkAllocation.restorable(roots, wo, req.materialId());
        if (!wo.getMaterialId().equals(req.materialId()) && (restored ? hasDerivedOrders(List.of(id)) : wo.getWoType() == WorkOrderType.REWORK
                || wo.getSourceWoId() != null || hasDerivedOrders(List.of(id)))) {
            throw new BizException("mes.error.workOrderProductLinked");
        }
        // 检验单属于原产品，换产品后不能再用来放行或继续录入
        if (!wo.getMaterialId().equals(req.materialId()) && inspectionMapper.exists(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getWoId, id).ne(MesInspection::getStatus, InspectionStatus.PENDING))) {
            throw new BizException("mes.error.workOrderInspected");
        }
        if (restored) {
            wo.setWoType(WorkOrderType.REWORK);
        }
        MesBom bom = resolveBom(req);
        Long workshop = lineService.productionDept(bom);
        workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate()
                .set(workshop != null, MesWorkOrder::getDeptId, workshop)
                .set(restored, MesWorkOrder::getWoType, WorkOrderType.REWORK)
                .set(MesWorkOrder::getMaterialId, req.materialId())
                .set(MesWorkOrder::getBomId, bom.getId())
                .set(MesWorkOrder::getQty, req.qty())
                .set(MesWorkOrder::getPlanStart, req.planStart())
                .set(MesWorkOrder::getPlanEnd, req.planEnd())
                .set(MesWorkOrder::getWarehouseId, req.warehouseId())
                .set(MesWorkOrder::getRemark, req.remark())
                .set(MesWorkOrder::getUpdateTime, LocalDateTime.now())
                .eq(MesWorkOrder::getId, id)
                .eq(MesWorkOrder::getStatus, WorkOrderStatus.DRAFT));
        lineService.delete(List.of(id));
        generateLines(wo, bom, req.qty());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void delete(List<Long> ids) {
        Set<Long> roots = reworkAllocation.lock(ids);
        ids.forEach(this::getDraft);
        if (hasDerivedOrders(ids)) {
            throw new BizException("mes.error.workOrderHasDerived");
        }
        // 一张处理单可分多次、分多行返工，表头只汇总最后一张。旧数据也可能只保存了表头关联。
        if (ncrMapper.exists(Wrappers.<QmsNcr>lambdaQuery().in(QmsNcr::getReworkWoId, ids))
                || ncrLineMapper.exists(Wrappers.<QmsNcrLine>lambdaQuery().in(QmsNcrLine::getReworkWoId, ids))) {
            throw new BizException("mes.error.workOrderReworkLinked");
        }
        // 检验单仍指向工单，删除后无法确认
        MesInspection inspection = Queries.first(inspectionMapper, Wrappers.<MesInspection>lambdaQuery()
                .in(MesInspection::getWoId, ids).orderByAsc(MesInspection::getId));
        if (inspection != null) {
            throw new BizException("mes.error.workOrderHasInspection", inspection.getInspNo());
        }
        reworkAllocation.check(roots, ids.stream().distinct().collect(Collectors.toMap(id -> id, id -> BigDecimal.ZERO)), true);
        lineService.delete(ids);
        workOrderMapper.deleteByIds(ids);
    }

    /** 删除一组草稿时不能给未选中的子单留下悬空来源 */
    private boolean hasDerivedOrders(List<Long> ids) {
        return workOrderMapper.exists(Wrappers.<MesWorkOrder>lambdaQuery()
                .in(MesWorkOrder::getSourceWoId, ids).notIn(MesWorkOrder::getId, ids));
    }

    /** 下达：车间可以开始领料、报工 */
    public void release(Long id) {
        getDraft(id);
        transit(id, Set.of(WorkOrderStatus.DRAFT), WorkOrderStatus.RELEASED, true);
    }

    /**
     * 关闭：未完工的工单不再生产，已领未用的物料请先退料。实时库存成本：尚未转入产品的净领料成本和工费，
     * 有完工时追加到已完工产品（只追加仍在库的部分），没有完工时为在制品损失、不进入库存（{@link MesStockCosts#applyClose}）
     */
    MesWorkOrder lockForClose(Long id) {
        Set<Long> roots = reworkAllocation.lock(List.of(id));
        MesWorkOrder wo = getAccessible(id);
        if (!wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.onlyReleasedProductionWorkOrdersClosed");
        }
        reworkAllocation.check(roots, Map.of(id, wo.getFinishedQty().add(wo.getScrapQty())), false);
        for (MesWoOp op : lineService.ops(id)) {
            if (op.getOutsourceOpenQty().signum() > 0) {
                throw new BizException("mes.error.workOrderHasOutsourcing", op.getName(), op.getOutsourceOpenQty().stripTrailingZeros().toPlainString());
            }
        }
        return wo;
    }

    /** 完工、关闭之后复核：返工没有实际领用足够的产品时，按净领用重新核对整棵拆分工单承担的返工数量 */
    void checkReworkEnded(Long id) {
        if (!reworkAllocation.consumed(workOrderMapper.selectById(id))) {
            reworkAllocation.check(reworkAllocation.lock(List.of(id)), Map.of(), false);
        }
    }

    /** 已锁定并补齐倒冲用料，结转实际成本 */
    void closeLocked(Long id) {
        transit(id, WorkOrderStatus.EXECUTABLE, WorkOrderStatus.CLOSED, false);
        checkReworkEnded(id);
        BigDecimal[] cost = stockCosts.applyClose(workOrderMapper.selectById(id));
        workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate().set(MesWorkOrder::getCloseCost, cost[0])
                .set(MesWorkOrder::getCloseStockCost, cost[1]).eq(MesWorkOrder::getId, id));
        eventPublisher.publishEvent(new WorkOrderClosedEvent(id));
    }

    /** 关闭前预览尚未转入产品的成本（金额需要「查看成本金额」权限，否则为空） */
    public WoCloseCostView closeCost(Long id) {
        MesWorkOrder wo = getAccessible(id);
        if (!wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.onlyReleasedProductionWorkOrdersClosed");
        }
        MesStockCosts.CloseCost c = stockCosts.closeCost(wo);
        boolean visible = costVisible();
        return new WoCloseCostView(c.standard(), wo.getFinishedQty(), visible,
                visible ? c.material() : null, visible ? c.conversion() : null,
                visible ? c.total() : null, visible ? c.toStock() : null, visible ? c.toExpense() : null);
    }

    // ---------------------------------------------------------------- 返工

    /**
     * 返工工单：用料为产品本身（领出待返工的产品），工序取产品的默认 BOM，完工后重新入库
     *
     * @return 草稿返工工单 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long createRework(WorkOrderRequest req, Long sourceWoId) {
        if (sourceWoId == null) {
            return insertRework(req, null);
        }
        lock(List.of(sourceWoId));
        MesWorkOrder source = getAccessible(sourceWoId);
        if (!source.getMaterialId().equals(req.materialId())) {
            throw new BizException("mes.error.workOrderProductLinked");
        }
        return insertRework(req, source);
    }

    /** 不合格品处置生成返工工单：能否处置由评审和审批决定，不按执行人（可能是审批人）的数据权限限制原工单 */
    @Transactional
    public Long createReworkOfNcr(WorkOrderRequest req, Long sourceWoId) {
        return insertRework(req, workOrderMapper.selectById(sourceWoId));
    }

    private Long insertRework(WorkOrderRequest req, MesWorkOrder source) {
        WorkOrderRequest draft = new WorkOrderRequest(req.materialId(), null, req.qty(), req.planStart(), req.planEnd(), req.warehouseId(),
                req.remark());
        return insertDraft(draft, WorkOrderSource.REWORK, null, WorkOrderType.REWORK, source);
    }

    // ---------------------------------------------------------------- 供领料、完工入库使用

    MesWorkOrder getAccessible(Long id) {
        return DataScopes.require(WO_RULE, () -> workOrderMapper.selectById(id), "mes.error.workOrderDoesNotExistAccess");
    }

    /**
     * 按 ID 顺序锁定工单，之后读取的数量在事务结束前不会被其他操作改变。涉及工单数量的操作都先锁定工单再读取、校验。
     * 锁定前读取过数据的事务使用 READ_COMMITTED，否则 MySQL 锁定后读到的仍是旧数据
     */
    void lock(Collection<Long> ids) {
        // 同时锁定拆分来源：完工、关闭时要核对整棵拆分工单的返工数量，不能先锁子单再等母单
        List<Long> list = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (!list.isEmpty()) {
            reworkAllocation.lock(list);
        }
    }

    /** 重新读取（不校验数据权限，调用方已校验） */
    MesWorkOrder reload(Long id) {
        return workOrderMapper.selectById(id);
    }

    MesWorkOrder getExecutable(Long id) {
        MesWorkOrder wo = getAccessible(id);
        if (!wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.workOrderNotReleasedProduction", wo.getWoNo());
        }
        return wo;
    }

    /** 报废入库：已下达、生产中的工单，以及完工 + 报废达到数量而完工、报废品还没有全部入库的工单 */
    MesWorkOrder getScrapReceivable(Long id) {
        MesWorkOrder wo = getAccessible(id);
        if (!wo.getStatus().isExecutable() && wo.getStatus() != WorkOrderStatus.COMPLETED) {
            throw new BizException("mes.error.workOrderNotReleasedProduction", wo.getWoNo());
        }
        return wo;
    }

    /** 首次领料、报工、完工入库后：已下达 → 生产中 */
    void markStarted(Long id) {
        workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate()
                .set(MesWorkOrder::getStatus, WorkOrderStatus.STARTED)
                .eq(MesWorkOrder::getId, id)
                .eq(MesWorkOrder::getStatus, WorkOrderStatus.RELEASED));
    }

    /** 报工报废：累计到工单的报废数量 */
    void addScrap(Long id, BigDecimal qty) {
        if (qty != null && qty.signum() > 0 && workOrderMapper.addScrap(id, qty) != 1) {
            throw new BizException("mes.error.finishedAndScrapExceedPlan");
        }
    }

    /** 撤销报工：锁定未结束的工单（与完工入库、关闭互斥），已完工、已关闭的报错 */
    void lockForRevoke(Long id) {
        if (workOrderMapper.lockExecutable(id) == 0) {
            throw new BizException("mes.error.reportRevokeWorkOrderEnded");
        }
    }

    /** 锁定已下达、生产中的工单（派工），之后读到的都是最新数量 */
    void lockExecutable(Long id) {
        if (workOrderMapper.lockExecutable(id) == 0) {
            MesWorkOrder wo = getAccessible(id);
            throw new BizException("mes.error.workOrderNotReleasedProduction", wo.getWoNo());
        }
    }

    /** 已下达、生产中的工单，不校验数据权限（从派给自己的任务报工，调用方已校验任务归属） */
    MesWorkOrder getExecutableUnscoped(Long id) {
        MesWorkOrder wo = workOrderMapper.selectById(id);
        if (wo == null || !wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.workOrderNotReleasedProduction", wo == null ? "" : wo.getWoNo());
        }
        return wo;
    }

    /** 撤销报工报废：从工单的报废数量中扣除 */
    void revokeScrap(Long id, BigDecimal qty) {
        if (qty.signum() > 0 && workOrderMapper.addScrap(id, qty.negate()) != 1) {
            throw new BizException("mes.error.workOrderStatusHasChangedRefresh");
        }
    }

    /**
     * 不经完工入库的完工（报工报废、改量后 完工 + 报废 达到工单数量）：工单完工，尚未转入产品的实时成本按关闭的规则追加到
     * 已完工产品（{@link MesStockCosts#applyClose}），记录在 closeCost / closeStockCost
     */
    void applyCompletionCost(Long id) {
        BigDecimal[] cost = stockCosts.applyClose(workOrderMapper.selectById(id));
        if (cost[0].signum() != 0) {
            workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate().set(MesWorkOrder::getCloseCost, cost[0])
                    .set(MesWorkOrder::getCloseStockCost, cost[1]).eq(MesWorkOrder::getId, id));
        }
    }

    /**
     * 完工入库满数量，或已有完工且 完工 + 报工报废 达到工单数量：已完工；
     * 计划下全部工单的完工数量达到计划数量时，计划自动关闭（不再参与 MRP；报废的部分不算完成计划）。
     * 发布 {@link WorkOrderCompletedEvent}（未完成的补料申请自动撤销），调用方须在事务中
     *
     * @return 是否由本次改为已完工
     */
    boolean markCompleted(Long id) {
        if (workOrderMapper.markCompleted(id) == 0) {
            return false;
        }
        eventPublisher.publishEvent(new WorkOrderCompletedEvent(id));
        MesWorkOrder wo = workOrderMapper.selectById(id);
        if (wo.getPlanId() == null) {
            return true;
        }
        MesPlan plan = planMapper.selectById(wo.getPlanId());
        if (plan != null && plan.getStatus() == PlanStatus.CONFIRMED
                && planMapper.selectFinishedQty(plan.getId()).compareTo(plan.getQty()) >= 0) {
            planMapper.update(Wrappers.<MesPlan>lambdaUpdate().set(MesPlan::getStatus, PlanStatus.CLOSED)
                    .set(MesPlan::getUpdateTime, LocalDateTime.now())
                    .eq(MesPlan::getId, plan.getId()).eq(MesPlan::getStatus, PlanStatus.CONFIRMED));
        }
        return true;
    }

    // ---------------------------------------------------------------- 内部

    private boolean costVisible() {
        return permissionService.hasPerm(WmsStockDocService.COST_PERM);
    }

    private static void hideCost(MesWorkOrder wo) {
        wo.setCloseCost(null);
        wo.setCloseStockCost(null);
    }

    private MesWorkOrder getDraft(Long id) {
        MesWorkOrder wo = getAccessible(id);
        if (wo.getStatus() != WorkOrderStatus.DRAFT) {
            throw new BizException("mes.error.workOrderHasReleasedCannotModified", wo.getWoNo());
        }
        return wo;
    }

    private void transit(Long id, Set<WorkOrderStatus> from, WorkOrderStatus to, boolean release) {
        var update = Wrappers.<MesWorkOrder>lambdaUpdate()
                .set(MesWorkOrder::getStatus, to)
                .set(MesWorkOrder::getUpdateTime, LocalDateTime.now())
                .eq(MesWorkOrder::getId, id)
                .in(MesWorkOrder::getStatus, from);
        if (release) {
            update.set(MesWorkOrder::getReleaseTime, LocalDateTime.now());
        }
        if (to == WorkOrderStatus.CLOSED) {
            // 无倒冲、无库存流水时，关闭仍会将未完工在产品转为损失，必须参加关闭月份的成本截止校验。
            LocalDateTime closedAt = LocalDateTime.now();
            periodGuard.checkStockOpen(closedAt.toLocalDate(), "mes.label.workOrder");
            update.set(MesWorkOrder::getCloseTime, closedAt);
        }
        if (workOrderMapper.update(update) == 0) {
            throw new BizException("mes.error.workOrderStatusHasChangedRefresh");
        }
    }

    /** 校验产品、BOM、仓库；不指定 BOM 时用默认 BOM */
    private MesBom resolveBom(WorkOrderRequest req) {
        WmsMaterial product = materialService.getStockable(List.of(req.materialId())).get(req.materialId());
        if (product.isSerialManaged() && req.qty().stripTrailingZeros().scale() > 0) {
            throw new BizException("mes.error.productSerialNumberManagedQuantityMust");
        }
        if (req.planStart() != null && req.planEnd() != null && req.planEnd().isBefore(req.planStart())) {
            throw new BizException("mes.error.plannedFinishDateCannotEarlierStart");
        }
        if (req.warehouseId() != null) {
            WmsWarehouse warehouse = warehouseService.get(req.warehouseId());
            if (warehouse.getStatus() != EnableStatus.ENABLED) {
                throw new BizException("mes.error.warehouseDisabled", warehouse.getName());
            }
        }
        MesBom bom;
        if (req.bomId() != null) {
            bom = bomService.getBom(req.bomId());
            if (!bom.getMaterialId().equals(req.materialId())) {
                throw new BizException("mes.error.bomDoesNotBelongProduct");
            }
        } else {
            bom = bomService.defaultBoms(List.of(req.materialId())).get(req.materialId());
            if (bom == null) {
                throw new BizException("mes.error.productHasNoDefaultBom", product.getCode(), product.getName());
            }
        }
        if (bom.getStatus() != EnableStatus.ENABLED) {
            throw new BizException("mes.error.bomDisabled", bom.getVersion());
        }
        return bom;
    }

    /**
     * 工程变更生效：使用原 BOM 的草稿工单改用新 BOM，按新 BOM 重新生成用料和工序（已下达的工单不变）
     *
     * @return 同步的工单数
     */
    @Transactional
    public int switchDraftBom(Long fromBomId, Long toBomId) {
        MesBom bom = bomService.getBom(toBomId);
        List<MesWorkOrder> drafts = workOrderMapper.selectList(Wrappers.<MesWorkOrder>lambdaQuery()
                .eq(MesWorkOrder::getBomId, fromBomId).eq(MesWorkOrder::getStatus, WorkOrderStatus.DRAFT).orderByAsc(MesWorkOrder::getId));
        int changed = 0;
        for (MesWorkOrder wo : drafts) {
            if (workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate().set(MesWorkOrder::getBomId, toBomId)
                    .set(MesWorkOrder::getUpdateTime, LocalDateTime.now()).eq(MesWorkOrder::getId, wo.getId())
                    .eq(MesWorkOrder::getStatus, WorkOrderStatus.DRAFT).eq(MesWorkOrder::getBomId, fromBomId)
                    .eq(MesWorkOrder::getQty, wo.getQty())) == 0) {
                continue;
            }
            lineService.delete(List.of(wo.getId()));
            generateLines(wo, bom, wo.getQty());
            changed++;
        }
        return changed;
    }
}
