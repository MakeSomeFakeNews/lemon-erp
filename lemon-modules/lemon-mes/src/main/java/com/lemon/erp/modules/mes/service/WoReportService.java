package com.lemon.erp.modules.mes.service;

import org.springframework.transaction.annotation.Isolation;
import com.lemon.erp.modules.mes.mapper.MesDispatchMapper;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.company.CompanyProfileProvider;
import com.lemon.erp.framework.period.BizPeriodGuard;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.mes.dto.ReportRequest;
import com.lemon.erp.modules.mes.entity.MesEquipment;
import com.lemon.erp.modules.mes.entity.MesInspection;
import com.lemon.erp.modules.mes.entity.MesReport;
import com.lemon.erp.modules.mes.entity.MesWoDoc;
import com.lemon.erp.modules.mes.entity.MesWoOp;
import com.lemon.erp.modules.mes.entity.MesWorkOrder;
import com.lemon.erp.modules.mes.event.OpOutsourceAcceptedEvent;
import com.lemon.erp.modules.mes.event.OpOutsourceRevokedEvent;
import com.lemon.erp.modules.mes.mapper.MesEquipmentMapper;
import com.lemon.erp.modules.mes.mapper.MesInspectionMapper;
import com.lemon.erp.modules.mes.mapper.MesReportMapper;
import com.lemon.erp.modules.mes.mapper.MesWoDocMapper;
import com.lemon.erp.modules.mes.mapper.MesWoOpMapper;
import com.lemon.erp.modules.mes.model.EquipmentStatus;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.WoDocKind;
import com.lemon.erp.modules.scm.model.ScmConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * 生产报工：按工序累计合格、报废数量与工时，计件工资，模具使用次数
 */
@Service
@RequiredArgsConstructor
public class WoReportService {

    private final MesWorkOrderService workOrderService;
    private final MesWoDocService woDocService;
    private final MesWoOpMapper woOpMapper;
    private final MesReportMapper reportMapper;
    private final MesDispatchMapper dispatchMapper;
    private final MesShiftService shiftService;
    private final MesEquipmentMapper equipmentMapper;
    private final MesInspectionMapper inspectionMapper;
    private final MesMoldService moldService;
    private final MesWoDocMapper woDocMapper;
    private final MesInspectionTaskService taskService;
    private final FqcCoverageService fqcService;
    private final MesStockCosts stockCosts;
    private final CompanyProfileProvider companyProfile;
    private final ApplicationEventPublisher eventPublisher;
    private final BizPeriodGuard periodGuard;

    /** 报工：合格 + 报废累计不超过工单数量；报废累计到工单，已有完工入库且 完工 + 报废 达到工单数量时工单完工 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void report(Long id, ReportRequest req) {
        workOrderService.lock(List.of(id));
        MesWorkOrder wo = workOrderService.getExecutable(id);
        Long operator = req.operatorId() != null ? req.operatorId() : SecurityUtils.getUserId();
        // 操作员有这道工序的派工时计入派工：填写了班次的只计入该班次或没有指定班次的，没有填写的优先当前班次
        MesWoOp op = woOpMapper.selectById(req.opId());
        Long shiftId = op == null ? null : shiftService.resolve(req.shiftId(), null, op.getWorkCenterId(), req.reportDate());
        Long dispatchId = dispatchMapper.selectMatch(req.opId(), operator, req.reportDate(), shiftId, req.shiftId() != null)
                .stream().findFirst().orElse(null);
        doReport(wo, req, dispatchId == null ? null : dispatchMapper.selectById(dispatchId));
    }

    /** 从派工任务报工：调用方已校验任务归属，不要求有工单的数据权限 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reportDispatch(MesDispatch dispatch, ReportRequest req) {
        workOrderService.lock(List.of(dispatch.getWoId()));
        doReport(workOrderService.getExecutableUnscoped(dispatch.getWoId()), req, dispatch);
    }

    private void doReport(MesWorkOrder wo, ReportRequest req, MesDispatch dispatch) {
        Long dispatchId = dispatch == null ? null : dispatch.getId();
        Long id = wo.getId();
        periodGuard.checkStockOpen(req.reportDate(), "mes.label.productionReport");
        MesWoOp op = woOpMapper.selectById(req.opId());
        if (op == null || !op.getWoId().equals(id)) {
            throw new BizException("mes.error.operationDoesNotBelongWorkOrder");
        }
        BigDecimal scrap = Decimals.nz(req.scrapQty());
        if (req.goodQty().signum() == 0 && scrap.signum() == 0 && req.hours().signum() == 0) {
            throw new BizException("mes.error.enterReportedQuantityHours");
        }
        // 工序顺序：本道累计（合格 + 报废）不能超过上道工序的累计合格数
        List<MesWoOp> ops = woOpMapper.selectByWo(id);
        MesWoOp prev = ops.stream().filter(o -> o.getSeq() < op.getSeq())
                .max(Comparator.comparing(MesWoOp::getSeq)).orElse(null);
        if (prev != null && op.getGoodQty().add(op.getScrapQty()).add(op.getOutsourceOpenQty()).add(req.goodQty()).add(scrap).compareTo(prev.getGoodQty()) > 0) {
            throw new BizException("mes.error.cumulativeGoodScrapOperationCannotExceed", op.getSeq(), op.getName(), prev.getSeq(), prev.getName(), prev.getGoodQty().stripTrailingZeros().toPlainString());
        }
        // 首件检验：首件检验合格前，该工序累计只能报工 1 件
        if (Integer.valueOf(1).equals(op.getFirstArticle())
                && op.getGoodQty().add(op.getScrapQty()).add(req.goodQty()).add(scrap).compareTo(BigDecimal.ONE) > 0
                && !firstArticlePassed(op.getId())) {
            throw new BizException("mes.error.operationRequiresPassedFirstArticleInspection", op.getSeq(), op.getName());
        }
        if (req.equipmentId() != null) {
            MesEquipment equipment = equipmentMapper.selectById(req.equipmentId());
            if (equipment == null || equipment.getStatus() == EquipmentStatus.SCRAPPED) {
                throw new BizException("mes.error.equipmentDoesNotExistHasScrapped");
            }
        }
        if (woOpMapper.addReport(op.getId(), req.goodQty(), scrap, req.hours(), wo.getQty()) == 0) {
            throw new BizException("mes.error.cumulativeGoodScrapQuantitiesOperationExceed", op.getSeq(), op.getName());
        }
        MesReport report = new MesReport();
        report.setWoId(id);
        report.setOpId(op.getId());
        report.setReportDate(req.reportDate());
        report.setGoodQty(req.goodQty());
        report.setScrapQty(scrap);
        report.setHours(req.hours());
        report.setRemark(req.remark());
        report.setOperatorId(req.operatorId() != null ? req.operatorId() : SecurityUtils.getUserId());
        report.setPieceWage(op.getPieceRate() == null ? null : req.goodQty().multiply(op.getPieceRate()).setScale(2, RoundingMode.HALF_UP));
        report.setCreateBy(SecurityUtils.getUserId());
        report.setEquipmentId(req.equipmentId());
        report.setMoldId(req.moldId());
        report.setDispatchId(dispatchId);
        report.setShiftId(shiftService.resolve(req.shiftId(), dispatch == null ? null : dispatch.getShiftId(), op.getWorkCenterId(), req.reportDate()));
        reportMapper.insert(report);
        if (req.moldId() != null) {
            int shots = moldService.use(req.moldId(), id, req.equipmentId(), report.getId(), req.reportDate(), req.goodQty().add(scrap));
            reportMapper.update(Wrappers.<MesReport>lambdaUpdate().set(MesReport::getShots, shots).eq(MesReport::getId, report.getId()));
        }
        if (dispatchId != null) {
            dispatchMapper.addDone(dispatchId, req.goodQty(), scrap, req.hours());
        }
        afterReport(wo, op, ops, report, true);
    }

    /**
     * 撤销报工（报错时使用，撤销后重新报工）：删除报工记录，扣回工序的合格、报废、工时，工单的报废数量和模具模次，计件工资随记录删除。
     * 已完工、已关闭的工单和已结账期间的不能撤销；撤销后的合格数不能少于下道工序已报工的数量，末道工序不能少于已完工入库的数量，
     * 报废数不能少于已报废入库的数量
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void revoke(Long id, Long reportId) {
        // 先锁定工单再读取，之后读到的都是最新数量
        workOrderService.lockForRevoke(id);
        MesWorkOrder wo = workOrderService.getExecutable(id);
        MesReport report = reportMapper.selectById(reportId);
        if (report == null || !report.getWoId().equals(id)) {
            throw new BizException("mes.error.reportDoesNotExist");
        }
        if (report.getOutsourceLogId() != null) {
            throw new BizException("mes.error.reportOfOutsource");
        }
        doRevoke(wo, report);
    }

    /** 工序委外收回的来源和加工费单价 */
    public record OutsourceSource(Long logId, String orderNo, Long supplierId, BigDecimal price, BigDecimal taxRate) {
    }

    /**
     * 工序委外收回：合格、报废记为该工序的报工（调用前已释放占用的委外数量），没有工时、操作员和计件工资。
     * 合格数量按单价计算加工费，记在报工记录上（工单成本取自它），并通知财务生成应付单；报废不付加工费
     */
    @Transactional
    public void reportOutsource(MesWorkOrder wo, Long opId, LocalDate date, BigDecimal good, BigDecimal scrap, OutsourceSource source) {
        if (good.add(scrap).signum() <= 0) {
            return;
        }
        List<MesWoOp> ops = woOpMapper.selectByWo(wo.getId());
        MesWoOp op = ops.stream().filter(o -> o.getId().equals(opId)).findFirst().orElseThrow();
        if (woOpMapper.addReport(opId, good, scrap, BigDecimal.ZERO, wo.getQty()) == 0) {
            throw new BizException("mes.error.cumulativeGoodScrapQuantitiesOperationExceed", op.getSeq(), op.getName());
        }
        MesReport report = new MesReport();
        report.setWoId(wo.getId());
        report.setOpId(opId);
        report.setReportDate(date);
        report.setGoodQty(good);
        report.setScrapQty(scrap);
        report.setHours(BigDecimal.ZERO);
        report.setRemark("工序委外 " + source.orderNo()); // i18n-ignore
        report.setOutsourceLogId(source.logId());
        BigDecimal amount = Decimals.money(good.multiply(source.price()));
        BigDecimal tax = ScmConstants.tax(amount, source.taxRate());
        report.setOutsourceAmount(amount);
        report.setOutsourceTax(tax);
        report.setOutsourceCost(companyProfile.smallScale() ? amount : amount.subtract(tax));
        reportMapper.insert(report);
        if (amount.signum() > 0) {
            eventPublisher.publishEvent(new OpOutsourceAcceptedEvent(report.getId(), source.orderNo(), source.supplierId(), date, amount, tax,
                    "工序委外加工费 工单 " + wo.getWoNo() + " " + op.getName() + " 合格 " + plain(good))); // i18n-ignore
        }
        afterReport(wo, op, ops, report, false);
    }

    /** 撤销工序委外的收回：撤销它生成的全部报工，限制与撤销报工相同；已转入完工产品的加工费一并冲减 */
    @Transactional
    public void revokeOutsource(MesWorkOrder wo, Long logId) {
        workOrderService.lockForRevoke(wo.getId());
        reportMapper.selectList(Wrappers.<MesReport>lambdaQuery().eq(MesReport::getOutsourceLogId, logId))
                .forEach(r -> doRevoke(workOrderService.reload(wo.getId()), r));
        stockCosts.afterOutsourceRevoked(workOrderService.reload(wo.getId()));
    }

    private void doRevoke(MesWorkOrder wo, MesReport report) {
        Long id = wo.getId();
        if (report.getOutsourceAmount() != null && report.getOutsourceAmount().signum() > 0) {
            eventPublisher.publishEvent(new OpOutsourceRevokedEvent(report.getId()));
        }
        List<MesWoOp> ops = woOpMapper.selectByWo(id);
        MesWoOp op = ops.stream().filter(o -> o.getId().equals(report.getOpId())).findFirst().orElseThrow();
        BigDecimal released = isLast(op, ops) ? fqcService.beforeRevoke(id) : BigDecimal.ZERO;
        if (reportMapper.deleteById(report.getId()) == 0) {
            throw new BizException("mes.error.reportDoesNotExist");
        }
        periodGuard.checkStockOpen(report.getReportDate(), "mes.label.productionReport");
        if (report.getDispatchId() != null) {
            dispatchMapper.addDone(report.getDispatchId(), report.getGoodQty().negate(), report.getScrapQty().negate(), report.getHours().negate());
        }
        if (report.getScrapQty().signum() > 0) {
            BigDecimal scrapLeft = Decimals.sum(ops, MesWoOp::getScrapQty).subtract(report.getScrapQty());
            BigDecimal received = Decimals.sum(woDocMapper.selectList(Wrappers.<MesWoDoc>lambdaQuery()
                    .eq(MesWoDoc::getWoId, id).eq(MesWoDoc::getKind, WoDocKind.SCRAP)), MesWoDoc::getTotalQty);
            if (received.compareTo(scrapLeft) > 0) {
                throw new BizException("mes.error.reportRevokeScrapReceived", plain(received));
            }
        }
        BigDecimal minGood = report.getGoodQty().signum() > 0 ? usedGood(wo, op, ops) : BigDecimal.ZERO;
        if (woOpMapper.revokeReport(op.getId(), report.getGoodQty(), report.getScrapQty(), report.getHours(), minGood) == 0) {
            throw new BizException("mes.error.reportRevokeQtyUsed", op.getSeq(), op.getName(), plain(minGood));
        }
        workOrderService.revokeScrap(id, report.getScrapQty());
        moldService.undoUse(report.getId());
        if (isLast(op, ops)) {
            fqcService.onReportRevoked(wo, report, released);
        }
    }

    /** 报工之后：工单开工、生成检验任务，报废累计到工单并检查是否完工 */
    private void afterReport(MesWorkOrder wo, MesWoOp op, List<MesWoOp> ops, MesReport report, boolean firstArticle) {
        BigDecimal scrap = report.getScrapQty();
        workOrderService.markStarted(wo.getId());
        workOrderService.addScrap(wo.getId(), scrap);
        taskService.onReport(wo, op, report.getId(), isLast(op, ops), firstArticle, report.getGoodQty(), scrap);
        // 报废的产品不会再生产出来：完工 + 报废达到工单数量时完工
        if (scrap.signum() > 0) {
            woDocService.completeIfDone(wo.getId(), report.getReportDate());
        }
    }

    private static boolean isLast(MesWoOp op, List<MesWoOp> ops) {
        return ops.stream().noneMatch(o -> o.getSeq() > op.getSeq());
    }

    /**
     * 工序的合格数中已被使用的数量：下道工序的累计报工和正在委外的数量，末道工序为已完工入库数量。
     * 使用数量本来就超过合格数的（没有报工就完工入库，之后才补报工），不受此限制
     */
    private static BigDecimal usedGood(MesWorkOrder wo, MesWoOp op, List<MesWoOp> ops) {
        BigDecimal used = ops.stream().filter(o -> o.getSeq() > op.getSeq()).min(Comparator.comparing(MesWoOp::getSeq))
                .map(next -> next.getGoodQty().add(next.getScrapQty()).add(next.getOutsourceOpenQty())).orElse(wo.getFinishedQty());
        return used.compareTo(op.getGoodQty()) > 0 ? BigDecimal.ZERO : used;
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    public PageResult<MesReport> reports(long current, long size, Long woId, LocalDate beginDate, LocalDate endDate) {
        if (woId != null) {
            workOrderService.getAccessible(woId);
        }
        Page<MesReport> page = Page.of(current, size);
        reportMapper.selectPageList(page, woId, beginDate, endDate);
        return PageResult.of(page);
    }

    /** 工序的首件检验已确认且不是不合格 */
    private boolean firstArticlePassed(Long woOpId) {
        return inspectionMapper.exists(Wrappers.<MesInspection>lambdaQuery()
                .eq(MesInspection::getWoOpId, woOpId).eq(MesInspection::getType, QcType.FAI)
                .eq(MesInspection::getStatus, InspectionStatus.CONFIRMED).ne(MesInspection::getResult, QcResult.FAIL));
    }
}
