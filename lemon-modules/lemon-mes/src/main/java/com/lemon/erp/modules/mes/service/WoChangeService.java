package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.record.ChangeLogger;
import com.lemon.erp.modules.mes.dto.WorkOrderRequest;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.mapper.MesDispatchMapper;
import com.lemon.erp.modules.mes.mapper.MesWorkOrderMapper;
import com.lemon.erp.modules.mes.model.DispatchStatus;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工单变更：改量（用料需求按新数量重算）、拆分（未开工的数量拆出新的草稿工单）
 */
@Service
@RequiredArgsConstructor
public class WoChangeService {

    private static final Map<String, String> CHANGE_FIELDS = ChangeLogger.fields("qty", "数量", // i18n-ignore
            "planStart", "计划开工", "planEnd", "计划完工"); // i18n-ignore

    private final MesWorkOrderService workOrderService;
    private final ReworkAllocation reworkAllocation;
    private final MesWoDocService woDocService;
    private final MesWorkOrderMapper workOrderMapper;
    private final MesDispatchMapper dispatchMapper;
    private final WoLineService lineService;
    private final FqcCoverageService fqcService;
    private final WmsMaterialService materialService;
    private final ChangeLogger changeLogger;
    private final BizPeriodGuard periodGuard;

    /**
     * 修改已下达工单的数量：不少于已完工数量和各工序已报工（合格 + 报废）数量；用料需求按新数量重算（已领超出的部分可退料）
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void changeQty(Long id, BigDecimal qty) {
        Set<Long> roots = reworkAllocation.lock(List.of(id));
        MesWorkOrder wo = workOrderService.getExecutable(id);
        WmsMaterial product = materialService.get(wo.getMaterialId());
        if (product.isSerialManaged() && qty.stripTrailingZeros().scale() > 0) {
            throw new BizException("mes.error.productSerialNumberManagedQuantityMust");
        }
        BigDecimal min = startedQty(wo);
        if (qty.compareTo(min) < 0 || qty.signum() <= 0) {
            throw new BizException("mes.error.quantityCannotLessFinishedReportedQuantity", min.stripTrailingZeros().toPlainString());
        }
        if (qty.compareTo(wo.getQty()) < 0) {
            reworkAllocation.check(roots, Map.of(id, qty), false);
        }
        // 已下达工单的数量决定完工成本和在产品的分摊，拆分母单也通过此入口。
        LocalDate changeDate = LocalDate.now();
        boolean changed = qty.compareTo(wo.getQty()) != 0;
        if (changed) {
            periodGuard.checkStockOpen(changeDate, "mes.label.workOrder");
        }
        Object before = workOrderMapper.selectById(id);
        int updated = workOrderMapper.update(Wrappers.<MesWorkOrder>lambdaUpdate().set(MesWorkOrder::getQty, qty)
                .set(MesWorkOrder::getUpdateTime, LocalDateTime.now()).eq(MesWorkOrder::getId, id));
        // 同一工单持锁后才取改前数量。同日多次改量按写入顺序回溯，拆分、重算用料失败时历史一起回滚。
        if (changed && (updated != 1 || workOrderMapper.insertQtyChange(id, changeDate, wo.getQty(), qty) != 1)) {
            throw new BizException("mes.error.workOrderStatusHasChangedRefresh");
        }
        lineService.recalcRequired(id, qty);
        fqcService.onQtyReduced(id);
        changeLogger.log("mes_work_order", id, before, workOrderMapper.selectById(id), CHANGE_FIELDS);
        // 完工 + 报废达到新的数量时完工
        woDocService.completeIfDone(id, changeDate);
    }

    /**
     * 拆分：从工单（草稿或已下达）未开工的数量中拆出一张新的草稿工单（同产品、同 BOM），原工单数量相应减少
     *
     * @return 新工单 ID
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long split(Long id, BigDecimal qty, LocalDate planStart, LocalDate planEnd) {
        // 子单与母单在同一事务内一增一减，改量校验会计入刚创建的子单。
        reworkAllocation.lock(List.of(id));
        MesWorkOrder wo = workOrderService.getAccessible(id);
        boolean draft = wo.getStatus() == WorkOrderStatus.DRAFT;
        if (!draft && !wo.getStatus().isExecutable()) {
            throw new BizException("mes.error.onlyDraftReleasedProductionWorkOrders");
        }
        BigDecimal free = wo.getQty().subtract(startedQty(wo));
        if (qty.signum() <= 0 || qty.compareTo(free) > 0 || qty.compareTo(wo.getQty()) >= 0) {
            throw new BizException("mes.error.splitQuantityMustGreaterLessWork", free.stripTrailingZeros().toPlainString());
        }
        Long newId = workOrderService.createSplit(new WorkOrderRequest(wo.getMaterialId(), wo.getBomId(), qty,
                planStart != null ? planStart : wo.getPlanStart(), planEnd != null ? planEnd : wo.getPlanEnd(), wo.getWarehouseId(),
                "拆分自 " + wo.getWoNo()), wo); // i18n-ignore
        BigDecimal left = wo.getQty().subtract(qty);
        if (draft) {
            workOrderService.update(id, new WorkOrderRequest(wo.getMaterialId(), wo.getBomId(), left, wo.getPlanStart(), wo.getPlanEnd(),
                    wo.getWarehouseId(), wo.getRemark()));
        } else {
            changeQty(id, left);
        }
        return newId;
    }

    /** 改量与拆分使用相同下限。每道工序都须容纳上游报废、已报工、在外加工和未完成派工 */
    private BigDecimal startedQty(MesWorkOrder wo) {
        Map<Long, BigDecimal> pending = new HashMap<>();
        dispatchMapper.selectList(Wrappers.<MesDispatch>lambdaQuery().eq(MesDispatch::getWoId, wo.getId())
                        .eq(MesDispatch::getStatus, DispatchStatus.PENDING))
                .forEach(d -> pending.merge(d.getOpId(), d.getRemainingQty(), BigDecimal::add));
        BigDecimal max = wo.getFinishedQty().add(wo.getScrapQty());
        BigDecimal priorScrap = BigDecimal.ZERO;
        for (MesWoOp op : lineService.ops(wo.getId())) {
            max = max.max(priorScrap.add(op.getGoodQty()).add(op.getScrapQty()).add(op.getOutsourceOpenQty())
                    .add(pending.getOrDefault(op.getId(), BigDecimal.ZERO)));
            priorScrap = priorScrap.add(op.getScrapQty());
        }
        return max;
    }
}
