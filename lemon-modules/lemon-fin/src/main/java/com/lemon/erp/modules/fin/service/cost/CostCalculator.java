package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.entity.FinCostLayer;
import com.lemon.erp.modules.fin.entity.FinMaterialCost;
import com.lemon.erp.modules.fin.entity.FinWoCost;
import com.lemon.erp.modules.fin.entity.FinWoMaterialCost;
import com.lemon.erp.modules.fin.service.cost.CostRows.Assembly;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostMaterial;
import com.lemon.erp.modules.fin.service.cost.CostRows.PriorIssue;
import com.lemon.erp.modules.fin.service.cost.CostRows.QtyAmount;
import com.lemon.erp.modules.fin.service.cost.CostRows.StockSums;
import com.lemon.erp.modules.fin.service.cost.CostRows.TradePart;
import com.lemon.erp.modules.fin.service.cost.CostRows.WoDocQty;
import com.lemon.erp.modules.fin.service.cost.CostRows.WoReport;
import com.lemon.erp.modules.fin.service.cost.CostRows.WorkOrderInfo;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.model.CostMethod;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockInType;
import com.lemon.erp.modules.wms.model.StockOutType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static com.lemon.erp.modules.fin.model.FinConstants.firstDay;
import static com.lemon.erp.modules.fin.model.FinConstants.periodOf;
import static com.lemon.erp.modules.fin.service.cost.Valuation.UNIT_SCALE;
import static com.lemon.erp.modules.fin.service.cost.Valuation.money;

/**
 * 成本核算的计算过程（纯计算，不访问数据库）：按「被领用物料 → 工单产品」的依赖顺序逐个物料计算，先算下层物料单价，
 * 再算用到它的工单成本，最后算产品单价。
 * <ul>
 *   <li>工单成本 = 期初在产品 + 本期领料（领用数量 × 物料单价）+ 人工 + 制造费用；完工产品成本按本期完工数量占剩余未完工数量的比例结转，
 *       工单全部完工时全部结转，其余为期末在产品；本期及之前关闭的工单剩余在产品转为损失</li>
 *   <li>月末一次加权平均单价 = (期初金额 + 采购金额 + 生产成本) / (期初数量 + 采购数量 + 生产数量)</li>
 *   <li>月末一次加权平均的工单净退回以前期间的领料时，不超过尚未转出的领料成本，全部退回正好冲完，退回的金额并入本月平均</li>
 *   <li>移动加权平均、先进先出按出入库的发生顺序逐笔计价（{@link Valuation}），本期出库总成本按数量分摊到领用、销售、其他出库</li>
 *   <li>组装的成套件按子件成本、拆卸的子件按成套件成本分摊入账；委外件入库成本 = 加工费 + 核销的子件成本</li>
 * </ul>
 * 一个实例只计算一次（{@link #compute()}）
 */
public final class CostCalculator {

    /** 不超过这个金额的是舍入尾差 */
    private static final BigDecimal RESIDUAL_LIMIT = new BigDecimal("0.05");
    /** 中间计算（按比例分摊）的小数位 */
    private static final int RATIO_SCALE = 10;
    /** 不计入其他入库的入库类型：退料、销售退货、委外收回冲减对应的出库；组装拆卸按子件成本计价 */
    private static final Set<StockInType> NOT_OTHER_IN = EnumSet.of(StockInType.PRODUCTION_RETURN, StockInType.SALES_RETURN,
            StockInType.OUTSOURCE_RETURN, StockInType.ASSEMBLY);

    private final CostSource src;
    private final int period;
    /** 物料 → 本期成本（按计算顺序） */
    private final Map<Long, FinMaterialCost> materials = new LinkedHashMap<>();
    /** 工单 → 本期成本（按计算顺序） */
    private final Map<Long, FinWoCost> woCosts = new LinkedHashMap<>();
    /** 委外件 → 本期核销用料的金额 */
    private final Map<Long, BigDecimal> outsourceConsumedAmount = new HashMap<>();
    /** 组装拆卸单号 → 入库物料 → 入库成本（按出库物料的成本计算，第一次用到时计算） */
    private final Map<String, Map<Long, BigDecimal>> assemblyAmounts = new HashMap<>();
    /** 有净退回的物料 → 按去向的逐笔出库金额 */
    private final Map<Long, ActualOut> actualOuts = new HashMap<>();
    /** 逐笔计价的其他入库金额，按收发类别保留红字及重估。 */
    private final Map<Long, Map<String, BigDecimal>> categoryReceipts = new HashMap<>();
    /** 正向按量分摊的其他出库成本，单列的采购退货价差不能摊给项目等领用方。 */
    private final Map<Long, OtherOutShares> otherOutBases = new HashMap<>();
    private final Set<Long> fullyConsumedParts = new HashSet<>();
    private final Map<Long, AmountSplit> outsourceParts = new HashMap<>();
    private final Map<Long, AmountSplit> assemblyParts = new HashMap<>();
    /** 物料 → 工单 → 已分配的领料金额（以前期间的净退料或平均单价舍入后需要补差的领料） */
    private final Map<Long, Map<Long, BigDecimal>> issueAmounts = new HashMap<>();
    /** 先进先出的本期结存批次 */
    private final List<FinCostLayer> closeLayers = new ArrayList<>();
    /** 工单各物料的累计领料和在产品余额 */
    private final List<FinWoMaterialCost> woMaterials = new ArrayList<>();

    public CostCalculator(CostSource src) {
        this.src = src;
        this.period = src.getPeriod();
    }

    /**
     * 计算结果
     *
     * @param materials               物料 → 本期成本（按计算顺序，不含没有任何数据的物料）
     * @param woCosts                 工单 → 本期成本（按计算顺序）
     * @param woMaterials             工单各物料的累计领料和在产品余额，供以后期间退料计价
     * @param closeLayers             先进先出的本期结存批次
     * @param outsourceConsumedAmount 委外件 → 本期核销用料的金额
     * @param assemblyAmounts         组装拆卸单号 → 入库物料 → 入库成本
     * @param actualOuts              有净退回的物料 → 按去向的逐笔出库金额，其余物料按平均出库单价
     * @param categoryReceipts        物料 → 收发类别 → 其他入库金额
     * @param otherOutBases           其他出库按量分摊的数量和金额，不含另列的采购退货价差
     * @param zeroCostWarnings        有出库但单价为 0 的物料（编码 名称）
     */
    public record CostResult(Map<Long, FinMaterialCost> materials, Map<Long, FinWoCost> woCosts,
                             List<FinWoMaterialCost> woMaterials, List<FinCostLayer> closeLayers,
                             Map<Long, BigDecimal> outsourceConsumedAmount, Map<String, Map<Long, BigDecimal>> assemblyAmounts,
                             Map<Long, ActualOut> actualOuts, Map<Long, Map<String, BigDecimal>> categoryReceipts,
                             Map<Long, OtherOutShares> otherOutBases, List<String> zeroCostWarnings) {
    }

    public CostResult compute() {
        // 依赖：工单领用的物料 → 工单产品；按拓扑顺序计算（有环时剩余的按编码顺序）
        Map<Long, Set<Long>> producers = new HashMap<>();
        Map<Long, Set<Long>> deps = new HashMap<>();
        for (Map.Entry<Long, WorkOrderInfo> e : src.getWorkOrders().entrySet()) {
            Long product = e.getValue().materialId();
            producers.computeIfAbsent(product, k -> new HashSet<>()).add(e.getKey());
            src.getWoDocs().getOrDefault(e.getKey(), Map.of()).forEach((m, v) -> {
                if (!m.equals(product) && (v.issue().signum() != 0 || v.returned().signum() != 0)) {
                    deps.computeIfAbsent(product, k -> new HashSet<>()).add(m);
                }
            });
        }
        // 委外件依赖核销的子件（先算子件单价）
        // 只有本期核销数与本期发料数一致时，才能直接分摊发料总额。跨期和冲销仍按核算单价。
        Map<Long, BigDecimal> unmatched = new HashMap<>(src.getOutsourceOut());
        src.getOutsourceConsume().forEach((product, parts) -> {
            deps.computeIfAbsent(product, k -> new HashSet<>()).addAll(parts.keySet());
            parts.forEach((part, qty) -> unmatched.computeIfPresent(part, (k, left) ->
                    qty.signum() < 0 ? null : left.subtract(qty)));
        });
        unmatched.forEach((part, qty) -> {
            if (qty.signum() == 0) {
                fullyConsumedParts.add(part);
            }
        });
        // 组装：成套件依赖子件；拆卸：子件依赖成套件
        for (Assembly a : src.getAssemblies()) {
            if (a.assemble()) {
                deps.computeIfAbsent(a.product(), k -> new HashSet<>()).addAll(a.parts().keySet());
            } else {
                a.parts().keySet().forEach(p -> deps.computeIfAbsent(p, k -> new HashSet<>()).add(a.product()));
            }
        }
        for (Long m : topoOrder(src.getMaterials().keySet(), deps)) {
            for (Long woId : producers.getOrDefault(m, Set.of())) {
                computeWo(woId);
            }
            computeMaterial(m, producers.getOrDefault(m, Set.of()));
        }
        // 计算过程中没有用到的组装拆卸单（不影响入库成本的计价）按最终单价计算，供凭证使用
        src.getAssemblies().forEach(this::assemblyAmounts);
        return new CostResult(Collections.unmodifiableMap(materials), Collections.unmodifiableMap(woCosts),
                Collections.unmodifiableList(woMaterials), Collections.unmodifiableList(closeLayers), Collections.unmodifiableMap(outsourceConsumedAmount),
                Collections.unmodifiableMap(assemblyAmounts), Collections.unmodifiableMap(actualOuts),
                Collections.unmodifiableMap(categoryReceipts), Collections.unmodifiableMap(otherOutBases), zeroCostWarnings());
    }

    private void computeWo(Long woId) {
        WorkOrderInfo wo = src.getWorkOrders().get(woId);
        Long product = wo.materialId();
        FinWoCost c = new FinWoCost();
        c.setPeriod(period);
        c.setWoId(woId);
        FinWoCost p = src.getPrevWo().get(woId);
        c.setWipOpen(p == null ? BigDecimal.ZERO : p.getWipClose());
        BigDecimal material = BigDecimal.ZERO;
        BigDecimal finished = BigDecimal.ZERO;
        Map<Long, QtyAmount> issued = new LinkedHashMap<>();
        for (Map.Entry<Long, WoDocQty> e : src.getWoDocs().getOrDefault(woId, Map.of()).entrySet()) {
            WoDocQty v = e.getValue();
            if (e.getKey().equals(product)) {
                finished = finished.add(v.finished());
            }
            if (e.getKey().equals(product)) {
                continue;
            }
            BigDecimal net = v.issue().subtract(v.returned());
            ActualOut out = actualOuts.get(e.getKey());
            BigDecimal actual = out == null ? issueAmounts.getOrDefault(e.getKey(), Map.of()).get(woId) : out.workOrderAmount(woId);
            // 领退数量相抵时，两笔单价不同也有金额
            BigDecimal amount = actual != null ? actual : money(net.multiply(unitOf(e.getKey())));
            material = material.add(amount);
            issued.put(e.getKey(), new QtyAmount(net, amount));
        }
        WoReport r = src.getWoReports().getOrDefault(woId, WoReport.ZERO);
        c.setHours(r.hours());
        c.setMaterialCost(material);
        c.setLaborCost(money(r.labor()));
        c.setOverheadCost(money(r.overhead()));
        c.setOutsourceCost(money(r.outsource()));
        c.setFinishedQty(finished);
        BigDecimal total = c.getWipOpen().add(material).add(c.getLaborCost()).add(c.getOverheadCost()).add(c.getOutsourceCost());
        BigDecimal remainingBefore = wo.qty().subtract(wo.finishedBefore());
        BigDecimal finishedAmount;
        // 本期从在产品转出的比例
        BigDecimal ratio = BigDecimal.ZERO;
        if (finished.signum() <= 0) {
            // 本期无产出，只有以前已有完工且应完工数已满足，才将退料、补报工等计入产品。
            // 从未产出的工单即使全数报废也没有产品可分摊，保留在产品直至关闭转损失。
            boolean completed = wo.finishedBefore().signum() > 0 && remainingBefore.signum() <= 0;
            finishedAmount = completed ? total : BigDecimal.ZERO;
            ratio = completed ? BigDecimal.ONE : BigDecimal.ZERO;
        } else if (finished.compareTo(remainingBefore) >= 0) {
            finishedAmount = total;
            ratio = BigDecimal.ONE;
        } else {
            ratio = finished.divide(remainingBefore, RATIO_SCALE, RoundingMode.HALF_UP);
            finishedAmount = money(total.multiply(finished).divide(remainingBefore, RATIO_SCALE, RoundingMode.HALF_UP));
        }
        c.setFinishedAmount(finishedAmount);
        // 红字金额是此前产出的成本冲减（见 isPriorOutput），本期完工数量不按负单价入库
        c.setUnitCost(finished.signum() <= 0 ? null : isPriorOutput(wo, c) ? BigDecimal.ZERO
                : finishedAmount.divide(finished, UNIT_SCALE, RoundingMode.HALF_UP));
        // 本期及之前关闭的工单不再生产，剩余在产品成本作为生产损失转出
        boolean closed = wo.status() == WorkOrderStatus.CLOSED && wo.closeDate() != null && periodOf(wo.closeDate()) <= period;
        BigDecimal remaining = total.subtract(finishedAmount);
        c.setLossAmount(closed ? remaining : BigDecimal.ZERO);
        c.setWipClose(closed ? BigDecimal.ZERO : remaining);
        woCosts.put(woId, c);
        carryMaterials(wo, issued, closed ? BigDecimal.ONE : ratio, c.getWipClose());
    }

    /**
     * 结转工单各物料的累计净领料，以及按完工比例转出后仍在在产品中的部分。以后期间退料按这里的实际金额冲减，不能再用数量和各期单价还原
     *
     * @param ratio    本期从在产品转出的比例
     * @param wipClose 工单期末在产品，各物料的余额合计不超过它
     */
    private void carryMaterials(WorkOrderInfo wo, Map<Long, QtyAmount> issued, BigDecimal ratio, BigDecimal wipClose) {
        Map<Long, PriorIssue> prior = src.priorIssues(wo.id());
        Set<Long> ids = new TreeSet<>(prior.keySet());
        ids.addAll(issued.keySet());
        ids.remove(wo.materialId());
        Map<Long, BigDecimal> wip = new LinkedHashMap<>();
        BigDecimal left = BigDecimal.ONE.subtract(ratio);
        List<FinWoMaterialCost> rows = new ArrayList<>();
        for (Long m : ids) {
            PriorIssue p = prior.getOrDefault(m, PriorIssue.ZERO);
            if (p.amount() == null) {
                // 以前期间没有核算单价，无法得知实际金额
                continue;
            }
            QtyAmount now = issued.getOrDefault(m, QtyAmount.ZERO);
            BigDecimal amount = p.wipAmount().add(now.amount()).max(BigDecimal.ZERO);
            FinWoMaterialCost c = new FinWoMaterialCost();
            c.setPeriod(period);
            c.setWoId(wo.id());
            c.setMaterialId(m);
            c.setIssuedQty(p.qty().add(now.qty()));
            c.setIssuedAmount(p.amount().add(now.amount()));
            c.setWipQty(p.wipQty().add(now.qty()).max(BigDecimal.ZERO).multiply(left).setScale(4, RoundingMode.HALF_UP));
            wip.put(m, amount.subtract(money(amount.multiply(ratio))));
            rows.add(c);
        }
        capTotal(wip, wipClose);
        rows.forEach(c -> c.setWipAmount(wip.get(c.getMaterialId())));
        woMaterials.addAll(rows);
    }

    /** 各项合计不超过 max（负数视为 0），超出的从金额最大的扣减 */
    static void capTotal(Map<Long, BigDecimal> amounts, BigDecimal max) {
        BigDecimal excess = Decimals.sum(amounts.values()).subtract(max.max(BigDecimal.ZERO));
        List<Long> order = amounts.keySet().stream().sorted(Comparator.comparing((Long m) -> amounts.get(m)).reversed()).toList();
        for (Long m : order) {
            if (excess.signum() <= 0) {
                return;
            }
            BigDecimal part = excess.min(amounts.get(m));
            amounts.put(m, amounts.get(m).subtract(part));
            excess = excess.subtract(part);
        }
    }

    /** 工单截至本期末已全部完工，或在本期之前已关闭：在产品已经转出，退料冲减产品成本或关闭损失 */
    private boolean transferred(WorkOrderInfo wo) {
        WoDocQty product = src.getWoDocs().getOrDefault(wo.id(), Map.of()).get(wo.materialId());
        BigDecimal finished = wo.finishedBefore().add(product == null ? BigDecimal.ZERO : product.finished());
        return finished.signum() > 0 && finished.compareTo(wo.qty()) >= 0
                || wo.status() == WorkOrderStatus.CLOSED && wo.closeDate() != null && periodOf(wo.closeDate()) < period;
    }

    /** 结转金额属于此前完工的产品：本期没有产出，或本期虽有产出但退料超过在产品成本 */
    private static boolean isPriorOutput(WorkOrderInfo wo, FinWoCost c) {
        return c.getFinishedAmount().signum() != 0 && wo.finishedBefore().signum() > 0
                && (c.getFinishedQty().signum() <= 0 || c.getFinishedAmount().signum() < 0);
    }

    private void computeMaterial(Long m, Set<Long> producerWos) {
        FinMaterialCost c = new FinMaterialCost();
        c.setPeriod(period);
        c.setMaterialId(m);
        FinMaterialCost p = src.getPrev().get(m);
        c.setOpenQty(p != null ? p.getCloseQty() : src.getOpenQtyFallback().getOrDefault(m, BigDecimal.ZERO));
        c.setOpenAmount(p != null ? p.getCloseAmount() : BigDecimal.ZERO);

        Map<TradeKind, QtyAmount> t = src.getTrade().getOrDefault(m, Map.of());
        QtyAmount pin = t.getOrDefault(TradeKind.PURCHASE_IN, QtyAmount.ZERO);
        QtyAmount pret = t.getOrDefault(TradeKind.PURCHASE_RETURN, QtyAmount.ZERO);

        BigDecimal issue = BigDecimal.ZERO;
        BigDecimal issueReturn = BigDecimal.ZERO;
        BigDecimal make = BigDecimal.ZERO;
        BigDecimal makeAmount = BigDecimal.ZERO;
        Map<Long, BigDecimal> issueWeights = new TreeMap<>();
        Map<Long, BigDecimal> netReturns = new HashMap<>();
        for (Map.Entry<Long, Map<Long, WoDocQty>> workOrder : src.getWoDocs().entrySet()) {
            WoDocQty v = workOrder.getValue().get(m);
            if (v == null) {
                continue;
            }
            BigDecimal net = v.issue().subtract(v.returned());
            if (net.signum() > 0) {
                issueWeights.put(workOrder.getKey(), net);
            } else if (net.signum() < 0) {
                netReturns.put(workOrder.getKey(), net.negate());
            }
            issue = issue.add(v.issue());
            issueReturn = issueReturn.add(v.returned());
            make = make.add(v.finished());
        }
        // 历史完工后的补报工、退料或报废可能只有金额，没有当期完工入库流水。
        Map<Long, BigDecimal> priorOutput = new LinkedHashMap<>();
        for (Long woId : producerWos) {
            FinWoCost wo = woCosts.get(woId);
            makeAmount = makeAmount.add(wo.getFinishedAmount());
            if (isPriorOutput(src.getWorkOrders().get(woId), wo)) {
                priorOutput.put(woId, wo.getFinishedAmount());
            }
        }
        // 组装得到的成套件、拆卸得到的子件按生产入库计：成本取所耗物料的成本
        BigDecimal assembled = src.getAssemblyIn().getOrDefault(m, BigDecimal.ZERO);
        if (assembled.signum() != 0) {
            make = make.add(assembled);
            makeAmount = makeAmount.add(assemblyInAmount(m));
        }
        StockSums s = src.getStock().getOrDefault(m, StockSums.ZERO);
        BigDecimal salesOut = s.salesOut();
        BigDecimal salesReturn = s.salesReturn();

        // 分开核对入库和退货，防止一正一负相抵后仍把采购差额分配为其他出入库。
        if (s.purchaseIn().compareTo(pin.qty()) != 0 || s.purchaseReturn().compareTo(pret.qty()) != 0) {
            throw new BizException("fin.error.costPurchaseQtyMismatch", period, m);
        }
        c.setPurchaseQty(pin.qty().subtract(pret.qty()));
        // 委外件：入库成本 = 加工费（采购入库金额）+ 核销的子件成本
        BigDecimal consumed = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> e : src.getOutsourceConsume().getOrDefault(m, Map.of()).entrySet()) {
            AmountSplit split = outsourceParts.get(e.getKey());
            consumed = consumed.add(split == null ? e.getValue().multiply(outUnit(e.getKey(), ActualOut.Kind.OUTSOURCE))
                    : split.take(e.getValue()));
        }
        consumed = money(consumed);
        if (consumed.signum() != 0) {
            outsourceConsumedAmount.put(m, consumed);
        }
        // 采购订单关闭的尾差调整（应付调整单）计入采购金额，与总账存货一致
        BigDecimal adjust = src.getPurchaseAdjust().getOrDefault(m, BigDecimal.ZERO);
        c.setPurchaseAmount(money(pin.amount().subtract(pret.amount())).add(consumed).add(adjust));
        c.setMakeQty(make);
        c.setMakeAmount(makeAmount);
        // 其他出入库 = 库存流水合计 - 已归类的业务
        c.setOtherInQty(s.inQty().subtract(pin.qty()).subtract(make).subtract(issueReturn).subtract(salesReturn));
        c.setOtherOutQty(s.outQty().subtract(pret.qty()).subtract(issue).subtract(salesOut));
        c.setIssueQty(issue.subtract(issueReturn));
        c.setSalesQty(salesOut.subtract(salesReturn));

        CostMethod method = method(m);
        c.setCostMethod(method);
        List<FifoValuation.Layer> layers = method == CostMethod.FIFO ? openingLayers(m, c) : List.of();
        // 历史完工的补计金额只有仍在库的部分调整期初成本，已耗用的部分转入销售成本，不改变本期新入库的单价。
        BigDecimal stockAdjustment = priorOutput.isEmpty() ? BigDecimal.ZERO
                : method == CostMethod.FIFO ? adjustLayers(carriedLayers(m, c), layers, priorOutput) : poolAdjustment(c, priorOutput);
        BigDecimal soldAdjustment = Decimals.sum(priorOutput.values()).subtract(stockAdjustment);
        BigDecimal baseQty = c.getOpenQty().add(c.getPurchaseQty()).add(make);
        BigDecimal baseAmount = c.getOpenAmount().add(c.getPurchaseAmount()).add(makeAmount).subtract(soldAdjustment);
        c.setCloseQty(baseQty.add(c.getOtherInQty()).subtract(c.getIssueQty()).subtract(c.getSalesQty()).subtract(c.getOtherOutQty()));
        if (method == CostMethod.WEIGHTED) {
            valueWeighted(c, m, baseQty, baseAmount, pret.qty().signum() > 0, netReturns);
        } else {
            // 上期完工仍有结存的补记金额，先调整期初成本，再按本期流水计价。
            Valuation v = method == CostMethod.FIFO ? new FifoValuation(layers, lastUnitCost(m))
                    : new MovingValuation(c.getOpenQty(), c.getOpenAmount().add(stockAdjustment), lastUnitCost(m));
            valueSequenced(c, m, v, baseAmount, consumed, adjust);
        }
        // 月末加权有结存时按单价计入各工单，由凭证单列舍入差额。清仓时需分完账面金额。
        boolean splitIssues = method == CostMethod.WEIGHTED ? c.getCloseQty().signum() == 0
                : !actualOuts.containsKey(m) && netReturns.isEmpty();
        if (splitIssues && !issueWeights.isEmpty()) {
            // 净退料已按各工单的实际金额入账。只有正向领料分摊剩余金额，合计必须与物料账一致。
            BigDecimal returned = Decimals.sum(issueAmounts.getOrDefault(m, Map.of()).values());
            BigDecimal issued = c.getIssueAmount().subtract(returned);
            if (Decimals.sum(issueWeights.values(), q -> money(q.multiply(c.getUnitCost()))).compareTo(issued) != 0) {
                // 按累计数量分到分，避免多张工单的舍入差都落在最后一张。
                AmountSplit split = new AmountSplit(new QtyAmount(Decimals.sum(issueWeights.values()), issued));
                Map<Long, BigDecimal> amounts = issueAmounts.computeIfAbsent(m, k -> new HashMap<>());
                issueWeights.forEach((wo, qty) -> amounts.put(wo, split.take(qty)));
            }
        }
        c.setSalesAmount(c.getSalesAmount().add(soldAdjustment));
        // 有本期流水时，即使领退、红字完全相抵，工单和凭证仍需要本期单价和各去向的实际金额。
        if (!src.getStock().containsKey(m) && isEmpty(c)) {
            return;
        }
        materials.put(m, c);
    }

    /**
     * 加权平均的结存不区分批次：以期初结存数量为上限，按占这些工单历史完工数量的比例计入期初成本。
     * 冲减不超过期初金额，避免留下负的结存成本
     */
    private static BigDecimal poolShare(BigDecimal onHand, BigDecimal finished, BigDecimal amount, BigDecimal openAmount) {
        if (onHand.signum() <= 0 || finished.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal share = onHand.compareTo(finished) >= 0 ? amount
                : money(amount.multiply(onHand).divide(finished, RATIO_SCALE, RoundingMode.HALF_UP));
        return share.max(openAmount.max(BigDecimal.ZERO).negate());
    }

    private BigDecimal poolAdjustment(FinMaterialCost c, Map<Long, BigDecimal> priorOutput) {
        return poolShare(c.getOpenQty(), finishedBefore(priorOutput), Decimals.sum(priorOutput.values()), c.getOpenAmount());
    }

    private BigDecimal finishedBefore(Map<Long, BigDecimal> priorOutput) {
        return Decimals.sum(priorOutput.keySet(), w -> src.getWorkOrders().get(w).finishedBefore());
    }

    /**
     * 先进先出：找到这些工单完工入库仍有结存的批次，只调整这些批次的金额，已出库的部分不计入。
     * 批次记录了来源工单；升级前结转的没有来源，按完工日期匹配。期初不是逐批结转的（首次使用先进先出等）没有批次日期，按数量比例调整
     *
     * @param dated 期初批次是否由上期逐批结转，带有实际入库日期
     * @return 计入结存的金额
     */
    private BigDecimal adjustLayers(boolean dated, List<FifoValuation.Layer> layers, Map<Long, BigDecimal> priorOutput) {
        List<FifoValuation.Layer> open = layers.stream().filter(l -> l.qty.signum() > 0).toList();
        BigDecimal adjusted = BigDecimal.ZERO;
        if (dated) {
            for (Map.Entry<Long, BigDecimal> e : priorOutput.entrySet()) {
                List<FifoValuation.Layer> own = open.stream().filter(l -> e.getKey().equals(l.woId)).toList();
                adjusted = adjusted.add(spread(own, poolShare(Decimals.sum(own, l -> l.qty), src.getWorkOrders().get(e.getKey()).finishedBefore(),
                        e.getValue(), Decimals.sum(own, l -> l.amount))));
            }
            open = open.stream().filter(l -> l.woId == null).toList();
            if (open.isEmpty()) {
                return adjusted;
            }
        }
        List<FifoValuation.Layer> unknown = open;
        if (!dated || priorOutput.keySet().stream().anyMatch(w -> !src.getPriorFinishes().containsKey(w))) {
            BigDecimal onHand = Decimals.sum(unknown, l -> l.qty);
            return adjusted.add(spread(unknown, poolShare(onHand, finishedBefore(priorOutput), Decimals.sum(priorOutput.values()),
                    Decimals.sum(unknown, l -> l.amount))));
        }
        // 完工日期 → 当日完工数量、按数量分到当日的补计金额
        Map<LocalDate, QtyAmount> byDate = new LinkedHashMap<>();
        priorOutput.forEach((w, amount) -> {
            Map<LocalDate, BigDecimal> finishes = src.getPriorFinishes().get(w);
            BigDecimal total = Decimals.sum(finishes.values());
            if (total.signum() > 0) {
                finishes.forEach((date, qty) -> byDate.merge(date,
                        new QtyAmount(qty, amount.multiply(qty).divide(total, RATIO_SCALE, RoundingMode.HALF_UP)),
                        (a, b) -> new QtyAmount(a.qty().add(b.qty()), a.amount().add(b.amount()))));
            }
        });
        for (Map.Entry<LocalDate, QtyAmount> e : byDate.entrySet()) {
            List<FifoValuation.Layer> batch = unknown.stream().filter(l -> e.getKey().equals(l.date)).toList();
            adjusted = adjusted.add(spread(batch, poolShare(Decimals.sum(batch, l -> l.qty), e.getValue().qty(),
                    money(e.getValue().amount()), Decimals.sum(batch, l -> l.amount))));
        }
        return adjusted;
    }

    /** 按数量分摊到各批次，冲减时每批不低于零，差额由仍有余额的批次承担 */
    private static BigDecimal spread(List<FifoValuation.Layer> layers, BigDecimal amount) {
        BigDecimal qty = Decimals.sum(layers, l -> l.qty);
        BigDecimal left = amount;
        for (FifoValuation.Layer l : layers) {
            BigDecimal part = l.qty.compareTo(qty) >= 0 ? left
                    : money(left.multiply(l.qty).divide(qty, RATIO_SCALE, RoundingMode.HALF_UP));
            part = part.max(l.amount.max(BigDecimal.ZERO).negate());
            l.amount = l.amount.add(part);
            left = left.subtract(part);
            qty = qty.subtract(l.qty);
        }
        for (FifoValuation.Layer l : layers) {
            if (left.signum() >= 0) {
                break;
            }
            BigDecimal part = left.max(l.amount.max(BigDecimal.ZERO).negate());
            l.amount = l.amount.add(part);
            left = left.subtract(part);
        }
        return amount.subtract(left);
    }

    /** 月末一次加权平均：出库、其他入库都按 (期初 + 采购 + 生产) 的平均单价计价 */
    private void valueWeighted(FinMaterialCost c, Long m, BigDecimal baseQty, BigDecimal baseAmount,
                               boolean purchaseReturned, Map<Long, BigDecimal> netReturns) {
        // 退回以前期间领料、不按本月平均单价计价的部分，视同按其金额入库
        Map<Long, WorkOrderLeft> priced = new LinkedHashMap<>();
        BigDecimal poolQty = baseQty;
        BigDecimal poolAmount = baseAmount;
        List<WorkOrderLeft> partial = new ArrayList<>();
        for (WorkOrderLeft r : priorReturns(m, netReturns)) {
            if (r.full()) {
                priced.put(r.woId(), r);
                poolQty = poolQty.add(r.returnQty());
                poolAmount = poolAmount.add(r.amount());
            } else {
                partial.add(r);
            }
        }
        BigDecimal unit = poolUnit(m, poolQty, poolAmount);
        // 部分退回按平均单价，超过尚未转出的领料成本的以后者为限。并入后平均单价只会下降，但仍高于该工单的单价，从最低的依次判断即可
        partial.sort(Comparator.comparing(r -> r.amount().divide(r.returnQty(), RATIO_SCALE, RoundingMode.HALF_UP)));
        for (WorkOrderLeft r : partial) {
            if (money(r.returnQty().multiply(unit)).compareTo(r.amount()) <= 0) {
                break;
            }
            priced.put(r.woId(), r);
            poolQty = poolQty.add(r.returnQty());
            poolAmount = poolAmount.add(r.amount());
            unit = poolUnit(m, poolQty, poolAmount);
        }
        // 高价批次以前期间已按平均单价耗用、本期才退货，退货金额超过结存：结存不低于零，差额单列在其他出库。
        // 结存正好退完、另有销售退回等留下实物的，这些实物按最近单价计价，不承担差额
        BigDecimal difference = BigDecimal.ZERO;
        if (purchaseReturned && poolQty.signum() <= 0 && c.getCloseQty().signum() == 0) {
            // 其他入库等补足退货缺口时，超退数量按最近单价计价。只有价差单列，不能当作舍入尾差转给销售或生产。
            difference = poolAmount.subtract(money(poolQty.multiply(unit)));
        } else if (poolAmount.signum() < 0 && (poolQty.signum() > 0 || poolQty.signum() == 0 && c.getCloseQty().signum() > 0)) {
            difference = poolAmount;
            unit = poolQty.signum() > 0 ? BigDecimal.ZERO : unit;
        }
        // 核定金额的退料单独冲减。清仓时普通退料也要逐单固定金额，不能让它们承担正向领料的尾差。
        BigDecimal averageQty = c.getIssueQty();
        Map<Long, BigDecimal> credits = new HashMap<>();
        for (var entry : netReturns.entrySet()) {
            WorkOrderLeft r = priced.get(entry.getKey());
            if (r != null || c.getCloseQty().signum() == 0) {
                BigDecimal amount = r == null ? money(entry.getValue().multiply(unit)) : r.amount();
                credits.put(entry.getKey(), amount.negate());
                averageQty = averageQty.add(entry.getValue());
            }
        }
        if (!credits.isEmpty()) {
            issueAmounts.put(m, credits);
        }
        c.setUnitCost(unit);
        c.setOtherInAmount(money(c.getOtherInQty().multiply(unit)));
        BigDecimal issued = money(averageQty.multiply(unit));
        c.setIssueAmount(issued.add(Decimals.sum(credits.values())));
        c.setSalesAmount(money(c.getSalesQty().multiply(unit)));
        c.setOtherOutAmount(money(c.getOtherOutQty().multiply(unit)).add(difference));
        BigDecimal closeAmount = baseAmount.add(c.getOtherInAmount()).subtract(c.getIssueAmount())
                .subtract(c.getSalesAmount()).subtract(c.getOtherOutAmount());
        // 期末数量为 0 时，尾差计入销售成本（或其他出库），避免留下金额
        if (c.getCloseQty().signum() == 0 && closeAmount.signum() != 0) {
            // 清仓时退料已逐单定价。即使领退相抵，也只有正向领料可以承担生产尾差。
            addOutResidual(c, closeAmount, new QtyAmount(averageQty, issued));
            closeAmount = BigDecimal.ZERO;
        } else if (c.getCloseQty().signum() > 0 && closeAmount.signum() < 0) {
            // 退货数量多于结存，由销售退回、其他入库补上的，剩余实物同样不能是负成本
            c.setOtherOutAmount(c.getOtherOutAmount().add(closeAmount));
            closeAmount = BigDecimal.ZERO;
        }
        c.setCloseAmount(closeAmount);
        // 清仓时分摊实际入账的其他出库金额，保留舍入尾差，扣除单列的采购退货价差。
        if (c.getCloseQty().signum() == 0) {
            splitOtherOut(c, new QtyAmount(c.getOtherOutQty(), c.getOtherOutAmount().subtract(difference)));
        }
    }

    private BigDecimal poolUnit(Long m, BigDecimal qty, BigDecimal amount) {
        return qty.signum() > 0 && amount.signum() >= 0 ? amount.divide(qty, UNIT_SCALE, RoundingMode.HALF_UP) : lastUnitCost(m);
    }

    /**
     * 工单本期净退回的数量，以及以前期间领料中可以冲减的成本
     *
     * @param full 全部退回
     */
    private record WorkOrderLeft(Long woId, BigDecimal returnQty, BigDecimal amount, boolean full) {
    }

    /** 月末加权平均：本期退料多于领料、退回以前期间领料的工单 */
    private List<WorkOrderLeft> priorReturns(Long m, Map<Long, BigDecimal> netReturns) {
        List<WorkOrderLeft> list = new ArrayList<>();
        netReturns.forEach((woId, qty) -> {
            WorkOrderInfo wo = src.getWorkOrders().get(woId);
            if (wo == null || m.equals(wo.materialId())) {
                return;
            }
            QtyAmount left = leftMaterial(m, woId, ActualOut.Sum.ZERO);
            if (left != null) {
                list.add(new WorkOrderLeft(woId, qty, left.amount().max(BigDecimal.ZERO), qty.compareTo(left.qty()) >= 0));
            }
        });
        return list;
    }

    /**
     * 移动加权平均、先进先出：按业务发生顺序逐笔计价，得到期末结存金额和其他入库金额；
     * 本期出库总成本 = 期初 + 采购 + 生产 + 其他入库 − 期末结存，领用、销售、其他出库按数量分摊（出库单价为本期出库的平均单价）
     */
    private void valueSequenced(FinMaterialCost c, Long m, Valuation v, BigDecimal baseAmount, BigDecimal consumed,
                                BigDecimal purchaseAdjust) {
        List<CostEvent> list = src.getEvents().getOrDefault(m, List.of());
        if (v instanceof FifoValuation) {
            list = fifoReturnBatches(list);
        }
        // 委外件核销的子件成本按采购入库数量分摊到各次入库
        BigDecimal purchaseQty = list.stream().filter(r -> r.is(StockInType.PURCHASE) && r.hasTrade())
                .map(CostEvent::qty).filter(q -> q.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal consumedLeft = consumed;
        // 未分类入库使用空键，和分类金额一起构成物料账的其他入库总额。
        Map<String, BigDecimal> otherIn = new HashMap<>();
        // 各去向逐笔的实际金额（扣除退回），净退回时按它计价
        ActualOut out = new ActualOut();
        IssueReturns returns = new IssueReturns();
        CostRevaluation revaluation = new CostRevaluation(list, v, out, returns, otherIn,
                new CostRevaluation.WorkOrders() {
                    @Override
                    public BigDecimal left(Long woId) {
                        QtyAmount left = leftMaterial(m, woId, out.workOrder(woId));
                        return left == null ? BigDecimal.ZERO : left.amount();
                    }

                    @Override
                    public BigDecimal clearedRemainder(Long woId) {
                        ActualOut.Sum issued = out.workOrder(woId);
                        PriorIssue prior = src.priorIssue(woId, m);
                        if (issued.qty().add(prior.qty()).signum() != 0 || prior.amount() == null) {
                            return BigDecimal.ZERO;
                        }
                        return reversiblePrior(m, woId, prior).amount().add(issued.amount());
                    }
                });
        for (CostEvent row : list) {
            BigDecimal qty = row.qty();
            if (qty.signum() == 0) {
                continue;
            }
            LocalDate date = row.bizDate();
            if (row.is(StockInType.PURCHASE) && row.hasTrade() && qty.signum() > 0) {
                BigDecimal share = purchaseQty.signum() > 0
                        ? money(consumed.multiply(qty).divide(purchaseQty, RATIO_SCALE, RoundingMode.HALF_UP)) : BigDecimal.ZERO;
                share = share.min(consumedLeft.max(BigDecimal.ZERO));
                consumedLeft = consumedLeft.subtract(share);
                byOrderItem(row, qty, tradeAmount(row, qty).add(share),
                        (item, q, a) -> v.purchase(date, q, a, row.orderId(), item));
            } else if (row.is(StockOutType.PURCHASE_RETURN) && row.hasTrade() && qty.signum() < 0) {
                byOrderItem(row, qty.negate(), tradeAmount(row, qty.negate()),
                        (item, q, a) -> revaluation.apply(v.returnOut(q, a, row.orderId(), item)));
            } else if (row.is(StockInType.ASSEMBLY) && qty.signum() > 0 && row.sourceNo() != null) {
                v.in(date, qty, assemblyEventAmount(row.sourceNo(), m, qty));
            } else if (row.woId() != null && qty.signum() > 0) {
                FinWoCost w = woCosts.get(row.woId());
                BigDecimal unit = w != null && w.getUnitCost() != null ? w.getUnitCost() : v.unit();
                v.in(date, qty, money(qty.multiply(unit)), row.woId());
            } else if (row.is(StockInType.PRODUCTION_RETURN) && row.issueWoId() != null && qty.signum() > 0) {
                Returned r = returnedMaterial(m, row.issueWoId(), qty, out, money(qty.multiply(v.unit())));
                v.in(date, qty, r.amount(), returns.returned(row, r.amount(), r.ratio()));
                out.add(row, qty.negate(), r.amount().negate());
            } else if (qty.signum() > 0) {
                BigDecimal amount = v.inAtCost(date, qty);
                if (isOtherIn(row)) {
                    otherIn.merge(row.ioCategory(), amount, BigDecimal::add);
                } else {
                    out.add(row, qty.negate(), amount.negate());
                }
            } else {
                BigDecimal cost = v.out(qty.negate(), row);
                // 红字入库单冲减其他入库
                if (isOtherIn(row)) {
                    otherIn.merge(row.ioCategory(), cost.negate(), BigDecimal::add);
                } else {
                    out.add(row, qty.negate(), cost);
                    if (row.issueWoId() != null) {
                        returns.issue(row);
                    }
                }
            }
        }
        // 尾差（分摊委外子件成本的四舍五入）计入最后结存
        if (consumedLeft.signum() != 0 && purchaseQty.signum() > 0) {
            v.adjust(consumedLeft);
        }
        // 采购尾差调整计入期末结存；期末没有结存时随出库成本转出（outValue 按含调整的采购金额计算）
        if (purchaseAdjust.signum() != 0 && c.getCloseQty().signum() > 0) {
            v.adjust(purchaseAdjust);
        }
        // 结存数量为零时，退货价差等不能留在存货中，随本期出库成本一起转出。
        BigDecimal closeAmount = c.getCloseQty().signum() == 0 ? BigDecimal.ZERO : v.closeAmount();
        c.setOtherInAmount(money(Decimals.sum(otherIn.values())));
        otherIn.remove(null);
        if (!otherIn.isEmpty()) {
            categoryReceipts.put(m, Map.copyOf(otherIn));
        }
        BigDecimal outQty = c.getIssueQty().add(c.getSalesQty()).add(c.getOtherOutQty());
        BigDecimal outValue = baseAmount.add(c.getOtherInAmount()).subtract(closeAmount);
        // 高价批次以前期间已耗用、本期才退货的价差单列在其他出库，不能让本期的出库成为负成本
        BigDecimal difference = v.difference();
        // 逐个去向判断：某张工单净退料时，不能因为同期有其他领用就改用平均单价
        boolean byCategory = out.hasReturned() && out.qty(ActualOut.Kind.ISSUE).compareTo(c.getIssueQty()) == 0
                && out.qty(ActualOut.Kind.SALES).compareTo(c.getSalesQty()) == 0;
        // 按平均单价计价时价差由全部出库分担；逐笔计价时仍单列，不能归到与它无关的销售、领料
        if (!byCategory && v instanceof MovingValuation && outQty.signum() > 0 && outValue.signum() >= 0) {
            difference = BigDecimal.ZERO;
        }
        outValue = outValue.subtract(difference);
        if (outQty.signum() > 0 && outValue.signum() < 0 && !byCategory) {
            // 本期的出库不能是负成本，物料与工单、项目取同一单价
            difference = difference.add(outValue);
            outValue = BigDecimal.ZERO;
        }
        BigDecimal unit;
        if (outQty.signum() > 0) {
            unit = outValue.divide(outQty, UNIT_SCALE, RoundingMode.HALF_UP);
        } else {
            unit = c.getCloseQty().signum() > 0 ? closeAmount.divide(c.getCloseQty(), UNIT_SCALE, RoundingMode.HALF_UP) : v.unit();
        }
        c.setCloseAmount(closeAmount);
        if (byCategory) {
            returnedByCategory(c, outValue, out, outQty.signum() > 0 ? v.unit() : unit);
            c.setOtherOutAmount(c.getOtherOutAmount().add(difference));
            actualOuts.put(m, out);
            splitParts(m, new QtyAmount(out.qty(ActualOut.Kind.OUTSOURCE), out.amount(ActualOut.Kind.OUTSOURCE)),
                    new QtyAmount(out.qty(ActualOut.Kind.ASSEMBLY), out.amount(ActualOut.Kind.ASSEMBLY)));
            closeLayers(c, m, v);
            return;
        }
        c.setUnitCost(unit.signum() < 0 ? BigDecimal.ZERO : unit);
        if (outQty.signum() > 0 && c.getIssueQty().signum() >= 0 && c.getSalesQty().signum() >= 0 && c.getOtherOutQty().signum() >= 0) {
            // 六位单价仅用于显示和参考。按实际金额分摊，销售优先取余，其次是领料，不能冲成负值。
            BigDecimal other = shareOf(outValue, c.getOtherOutQty(), outQty);
            BigDecimal left = outValue.subtract(other);
            BigDecimal issue = c.getSalesQty().signum() == 0 ? left : shareOf(outValue, c.getIssueQty(), outQty).min(left);
            c.setOtherOutAmount(other);
            // 其他出库从累计数量零开始按同一个分母分配，不能对已舍入的 other 再次按比例舍入。
            splitOtherOut(c, new QtyAmount(outQty, outValue));
            c.setIssueAmount(issue);
            c.setSalesAmount(left.subtract(issue));
        } else {
            BigDecimal outUnit = outQty.signum() > 0 ? unit : BigDecimal.ZERO;
            c.setIssueAmount(money(c.getIssueQty().multiply(outUnit)));
            c.setSalesAmount(money(c.getSalesQty().multiply(outUnit)));
            c.setOtherOutAmount(money(c.getOtherOutQty().multiply(outUnit)));
            BigDecimal residual = outValue.subtract(c.getIssueAmount()).subtract(c.getSalesAmount()).subtract(c.getOtherOutAmount());
            addOutResidual(c, residual, new QtyAmount(c.getIssueQty(), c.getIssueAmount()));
        }
        c.setOtherOutAmount(c.getOtherOutAmount().add(difference));
        closeLayers(c, m, v);
    }

    /**
     * 同一物料、工单、业务日的连续退料按一批计价。跨期的末笔退料会冲完剩余领料成本，
     * 单独成批会把之后的采购退货价差集中到末笔的耗用方。遇到其他出入库必须保持原有先后顺序。
     */
    private static List<CostEvent> fifoReturnBatches(List<CostEvent> events) {
        List<CostEvent> batches = new ArrayList<>(events.size());
        for (CostEvent row : events) {
            if (!batches.isEmpty() && row.issueWoId() != null && row.qty().signum() > 0 && row.is(StockInType.PRODUCTION_RETURN)) {
                int last = batches.size() - 1;
                CostEvent prev = batches.get(last);
                if (row.issueWoId().equals(prev.issueWoId()) && row.bizDate() != null && row.bizDate().equals(prev.bizDate())
                        && prev.qty().signum() > 0 && prev.is(StockInType.PRODUCTION_RETURN)) {
                    batches.set(last, new CostEvent(row.materialId(), row.bizDate(), row.bizType(), row.docKind(), row.sourceNo(),
                            prev.qty().add(row.qty()), row.tradeQty(), row.tradeNet(), row.woId(), row.orderId(), row.issueWoId(),
                            row.projectId(), row.parts()));
                    continue;
                }
            }
            batches.add(row);
        }
        return batches;
    }

    private interface PartValuation {
        void accept(Long orderItemId, BigDecimal qty, BigDecimal amount);
    }

    /** 同一采购单据的同一物料可能来自价格不同的订单行，按订单行分别计价，尾差计入最后一行 */
    private static void byOrderItem(CostEvent row, BigDecimal qty, BigDecimal amount, PartValuation target) {
        List<TradePart> parts = row.parts().stream().filter(p -> p.qty().signum() > 0).toList();
        BigDecimal totalQty = Decimals.sum(parts, TradePart::qty);
        BigDecimal totalNet = Decimals.sum(parts, TradePart::net);
        if (parts.size() < 2) {
            target.accept(parts.isEmpty() ? null : parts.get(0).orderItemId(), qty, amount);
            return;
        }
        BigDecimal leftQty = qty;
        BigDecimal leftAmount = amount;
        for (int i = 0; i < parts.size(); i++) {
            TradePart p = parts.get(i);
            boolean last = i == parts.size() - 1;
            BigDecimal q = last ? leftQty : qty.multiply(p.qty()).divide(totalQty, 4, RoundingMode.HALF_UP);
            // 分摊的委外用料按数量，采购金额按各行金额
            BigDecimal a = last ? leftAmount : money(totalNet.multiply(qty).divide(totalQty, RATIO_SCALE, RoundingMode.HALF_UP)
                    .subtract(amount).negate().multiply(p.qty()).divide(totalQty, RATIO_SCALE, RoundingMode.HALF_UP)
                    .add(p.net().multiply(qty).divide(totalQty, RATIO_SCALE, RoundingMode.HALF_UP)));
            target.accept(p.orderItemId(), q, a);
            leftQty = leftQty.subtract(q);
            leftAmount = leftAmount.subtract(a);
        }
    }

    /**
     * 生产退料的金额：全部退回时正好冲完该工单这种物料尚未转出的实际领料成本；领料都在本期的，部分退回按平均领料成本；
     * 还有以前期间领料的，部分退回按当前成本，但不超过尚未转出的领料成本，工单不会出现负的投入。
     * 已随完工转出的不再冲减；工单已全部完工（或以前期间已关闭）的，按全部领料成本冲减产品（或损失）
     *
     * @param current 按当前结存成本计的金额
     */
    private Returned returnedMaterial(Long m, Long woId, BigDecimal qty, ActualOut out, BigDecimal current) {
        QtyAmount left = leftMaterial(m, woId, out.workOrder(woId));
        if (left == null) {
            return new Returned(current, BigDecimal.ZERO);
        }
        BigDecimal amount = left.amount().max(BigDecimal.ZERO);
        if (qty.compareTo(left.qty()) >= 0) {
            return new Returned(amount, BigDecimal.ONE);
        }
        if (src.priorIssue(woId, m).qty().signum() == 0) {
            // 入库金额按分记账，后续重估的分摊比例保留计算精度（例如 5/6）。
            return new Returned(amount.multiply(qty).divide(left.qty(), Decimals.MONEY_SCALE, Decimals.ROUNDING),
                    qty.divide(left.qty(), CostRevaluation.PRECISION));
        }
        return current.compareTo(amount) < 0 ? new Returned(current, BigDecimal.ZERO) : new Returned(amount, BigDecimal.ONE);
    }

    /**
     * 生产退料的计价
     *
     * @param ratio 占该工单尚未退回的领料成本的比例，按当前成本计价的为 0
     */
    private record Returned(BigDecimal amount, BigDecimal ratio) {
    }

    /**
     * 工单某种物料可以冲减的领料数量和成本：以前期间的在产品余额（工单已全部转出的为全部领料）加上本期净领料
     *
     * @param issued 本期净领料
     * @return 没有领料，或以前期间没有核算单价时为空
     */
    private QtyAmount leftMaterial(Long m, Long woId, ActualOut.Sum issued) {
        PriorIssue prior = src.priorIssue(woId, m);
        if (prior.amount() == null || prior.qty().add(issued.qty()).signum() <= 0) {
            return null;
        }
        QtyAmount open = reversiblePrior(m, woId, prior);
        return new QtyAmount(open.qty().add(issued.qty()), open.amount().add(issued.amount()));
    }

    /** 退料和采购退货重估都按同一个期初可冲减余额计算。 */
    private QtyAmount reversiblePrior(Long m, Long woId, PriorIssue prior) {
        WorkOrderInfo wo = src.getWorkOrders().get(woId);
        // 返工等领用工单产品本身的，不在各物料的在产品余额中
        boolean all = wo == null || m.equals(wo.materialId()) || transferred(wo);
        return all ? new QtyAmount(prior.qty(), prior.amount()) : new QtyAmount(prior.wipQty(), prior.wipAmount());
    }

    /**
     * 本期退回多于领用（或销售）时没有可用的平均出库单价：领料、销售按逐笔的实际金额，其余为其他出库；
     * 没有其他出库时，尾差计入销售或领料，较大的差额（退货价差等）仍单列其他出库，不归到无关的销售、工单
     */
    private static void returnedByCategory(FinMaterialCost c, BigDecimal outValue, ActualOut out, BigDecimal currentUnit) {
        BigDecimal issue = out.amount(ActualOut.Kind.ISSUE);
        BigDecimal sales = out.amount(ActualOut.Kind.SALES);
        // 单价供没有逐笔来源的计算和下期参考
        c.setUnitCost(out.unit(c.getIssueQty().signum() != 0 ? ActualOut.Kind.ISSUE : ActualOut.Kind.SALES, currentUnit));
        c.setIssueAmount(issue);
        c.setSalesAmount(sales);
        BigDecimal rest = outValue.subtract(issue).subtract(sales);
        c.setOtherOutAmount(BigDecimal.ZERO);
        // 红字与正向出库即使数量相抵，实际价差仍属于其他出库。
        if (c.getOtherOutQty().signum() != 0 || out.amount(ActualOut.Kind.OTHER).signum() != 0
                || rest.abs().compareTo(RESIDUAL_LIMIT) > 0) {
            c.setOtherOutAmount(rest);
        } else if (c.getSalesQty().signum() != 0 || sales.signum() != 0) {
            c.setSalesAmount(sales.add(rest));
        } else {
            c.setIssueAmount(issue.add(rest));
            out.addIssueDifference(rest);
        }
    }

    private void closeLayers(FinMaterialCost c, Long m, Valuation v) {
        if (v instanceof FifoValuation fifo && c.getCloseQty().signum() != 0) {
            int seq = 1;
            for (FifoValuation.Layer l : fifo.closingLayers()) {
                FinCostLayer layer = new FinCostLayer();
                layer.setPeriod(period);
                layer.setMaterialId(m);
                layer.setSeq(seq++);
                layer.setInDate(l.date);
                layer.setQty(l.qty);
                layer.setAmount(l.amount);
                layer.setWoId(l.woId);
                layer.setOrderId(l.orderId);
                layer.setOrderItemId(l.orderItemId);
                closeLayers.add(layer);
            }
        }
    }

    /** 物料本期组装拆卸入库的成本合计 */
    private BigDecimal assemblyInAmount(Long m) {
        BigDecimal total = BigDecimal.ZERO;
        for (Assembly a : src.getAssemblies()) {
            total = total.add(assemblyAmounts(a).getOrDefault(m, BigDecimal.ZERO));
        }
        return total;
    }

    /** 逐笔计价时一笔组装拆卸入库的金额：该单中此物料的入库成本（按数量比例） */
    private BigDecimal assemblyEventAmount(String assemblyNo, Long m, BigDecimal qty) {
        Assembly a = src.getAssemblies().stream().filter(x -> x.no().equals(assemblyNo)).findFirst().orElse(null);
        if (a == null) {
            return BigDecimal.ZERO;
        }
        BigDecimal amount = assemblyAmounts(a).getOrDefault(m, BigDecimal.ZERO);
        BigDecimal docQty = a.assemble() ? a.qty() : a.parts().getOrDefault(m, BigDecimal.ZERO);
        return docQty.signum() == 0 || docQty.compareTo(qty) == 0 ? amount
                : money(amount.multiply(qty).divide(docQty, RATIO_SCALE, RoundingMode.HALF_UP));
    }

    /**
     * 一张组装拆卸单的入库成本：组装的成套件 = Σ 子件数量 × 子件单价；拆卸时成套件成本（数量 × 单价）
     * 按子件数量 × 参考单价（上期单价或参考成本价，都没有时按数量）分摊到各子件（见 {@link #allocate}）。
     * 第一次用到时按当时已算出的单价计算并缓存
     */
    private Map<Long, BigDecimal> assemblyAmounts(Assembly a) {
        return assemblyAmounts.computeIfAbsent(a.no(), no -> allocateAssembly(a));
    }

    private Map<Long, BigDecimal> allocateAssembly(Assembly a) {
        Map<Long, BigDecimal> result = new LinkedHashMap<>();
        if (a.assemble()) {
            BigDecimal total = BigDecimal.ZERO;
            for (Map.Entry<Long, BigDecimal> e : a.parts().entrySet()) {
                total = total.add(assemblyOut(e.getKey(), e.getValue()));
            }
            result.put(a.product(), total);
            return result;
        }
        BigDecimal total = assemblyOut(a.product(), a.qty());
        Map<Long, BigDecimal> weights = new LinkedHashMap<>();
        a.parts().forEach((p, q) -> weights.put(p, q.multiply(lastUnitCost(p))));
        if (Decimals.sum(weights.values()).signum() == 0) {
            weights.clear();
            weights.putAll(a.parts());
        }
        allocate(total, weights).forEach((p, amount) -> result.merge(p, amount, BigDecimal::add));
        return result;
    }

    private BigDecimal assemblyOut(Long material, BigDecimal qty) {
        AmountSplit split = assemblyParts.get(material);
        return split == null ? money(qty.multiply(outUnit(material, ActualOut.Kind.ASSEMBLY))) : split.take(qty);
    }

    /** 各次使用取累计金额之差，全部用完时恰好结清。 */
    static final class AmountSplit {
        private final QtyAmount base;
        private BigDecimal done = BigDecimal.ZERO;
        private BigDecimal given = BigDecimal.ZERO;

        AmountSplit(QtyAmount base) {
            this.base = base;
        }

        BigDecimal take(BigDecimal qty) {
            if (qty.signum() == 0) {
                return BigDecimal.ZERO;
            }
            done = done.add(qty);
            BigDecimal amount = shareOf(base.amount(), done, base.qty());
            BigDecimal delta = amount.subtract(given);
            given = amount;
            return delta;
        }
    }

    /** 凭证和后续产品计价使用同一份金额。其余部分再按部门领用和其他收发类别拆分。 */
    record OtherOutShares(BigDecimal project, BigDecimal outsource, BigDecimal service, BigDecimal assembly, QtyAmount rest) {
    }

    private void splitOtherOut(FinMaterialCost c, QtyAmount basis) {
        Long m = c.getMaterialId();
        BigDecimal qty = c.getOtherOutQty();
        if (qty.signum() <= 0 || basis.amount().signum() < 0) {
            return;
        }
        BigDecimal project = src.getProjectOut().getOrDefault(m, BigDecimal.ZERO);
        BigDecimal outsource = src.getOutsourceOut().getOrDefault(m, BigDecimal.ZERO);
        BigDecimal service = src.getServiceOut().getOrDefault(m, BigDecimal.ZERO);
        BigDecimal assembly = src.getAssemblyOut().getOrDefault(m, BigDecimal.ZERO);
        BigDecimal rest = qty.subtract(project).subtract(outsource).subtract(service).subtract(assembly);
        // 净退回和数量相抵的场景保留原来的单价或逐笔计价规则。
        if (project.signum() < 0 || outsource.signum() < 0 || service.signum() < 0 || assembly.signum() < 0 || rest.signum() < 0) {
            return;
        }
        AmountSplit split = new AmountSplit(basis);
        OtherOutShares shares = new OtherOutShares(split.take(project), split.take(outsource), split.take(service),
                split.take(assembly), new QtyAmount(rest, split.take(rest)));
        otherOutBases.put(m, shares);
        splitParts(m, new QtyAmount(outsource, shares.outsource()), new QtyAmount(assembly, shares.assembly()));
    }

    /** 逐笔计价和平均计价都按发料金额累计分摊，避免多笔核销分别乘单价产生尾差。 */
    private void splitParts(Long m, QtyAmount outsource, QtyAmount assembly) {
        if (outsource.qty().signum() > 0 && outsource.amount().signum() >= 0 && fullyConsumedParts.contains(m)) {
            outsourceParts.put(m, new AmountSplit(outsource));
        }
        if (assembly.qty().signum() > 0 && assembly.amount().signum() >= 0) {
            assemblyParts.put(m, new AmountSplit(assembly));
        }
    }

    static BigDecimal shareOf(BigDecimal total, BigDecimal qty, BigDecimal all) {
        return total.multiply(qty).divide(all, Decimals.MONEY_SCALE, Decimals.ROUNDING);
    }

    /**
     * 按权重分摊金额（保留 2 位），尾差计入最后一个；每项不超过剩余金额，逐项进位时最后一个不会变号；权重合计为 0 时除最后一个外都为 0
     *
     * @return 与 weights 顺序一致
     */
    static Map<Long, BigDecimal> allocate(BigDecimal total, Map<Long, BigDecimal> weights) {
        BigDecimal weightSum = Decimals.sum(weights.values());
        Map<Long, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal allocated = BigDecimal.ZERO;
        List<Long> keys = new ArrayList<>(weights.keySet());
        for (int i = 0; i < keys.size(); i++) {
            Long k = keys.get(i);
            BigDecimal amount = i == keys.size() - 1 ? total.subtract(allocated)
                    : weightSum.signum() == 0 ? BigDecimal.ZERO
                    : shareOf(total, weights.get(k), weightSum);
            BigDecimal left = total.subtract(allocated);
            amount = total.signum() >= 0 ? amount.min(left) : amount.max(left);
            result.put(k, amount);
            allocated = allocated.add(amount);
        }
        return result;
    }

    /** 已核算物料的本期单价，尚未核算（有环）时取上期单价 */
    private BigDecimal unitOf(Long m) {
        FinMaterialCost c = materials.get(m);
        return c != null ? c.getUnitCost() : lastUnitCost(m);
    }

    /** 某一去向的出库单价：有净退回的物料取该去向的实际均价 */
    private BigDecimal outUnit(Long m, ActualOut.Kind kind) {
        ActualOut out = actualOuts.get(m);
        return out == null ? unitOf(m) : out.unit(kind, unitOf(m));
    }

    /** 出库金额的尾差：依次计入销售成本、生产领用、其他出库 */
    private static void addOutResidual(FinMaterialCost c, BigDecimal residual, QtyAmount issueBasis) {
        if (residual.signum() == 0) {
            return;
        }
        if (c.getSalesQty().signum() <= 0 && c.getCloseQty().signum() == 0
                && issueBasis.qty().signum() <= 0 && c.getOtherOutQty().signum() <= 0) {
            // 无正向出库，单独的采购尾差调整仍转入销售成本。
            c.setSalesAmount(c.getSalesAmount().add(residual));
            return;
        }
        // 很小的销售或领用金额可能不足一分。冲减以其原金额为限，余下部分继续分配。
        if (c.getSalesQty().signum() > 0) {
            BigDecimal part = residual.max(c.getSalesAmount().max(BigDecimal.ZERO).negate());
            c.setSalesAmount(c.getSalesAmount().add(part));
            residual = residual.subtract(part);
        }
        if (issueBasis.qty().signum() > 0 && residual.signum() != 0) {
            BigDecimal part = residual.max(issueBasis.amount().max(BigDecimal.ZERO).negate());
            c.setIssueAmount(c.getIssueAmount().add(part));
            residual = residual.subtract(part);
        }
        c.setOtherOutAmount(c.getOtherOutAmount().add(residual));
    }

    /** 其他入库：入库单（非采购、完工、退货）和盘盈；退料、销售退货冲减出库，不计入其他入库 */
    static boolean isOtherIn(CostEvent row) {
        if (row.isAny(NOT_OTHER_IN)) {
            return false;
        }
        StockBizType kind = row.docKind();
        return kind == null ? row.qty().signum() > 0 : kind == StockBizType.IN;
    }

    /** 采购入库 / 退货单据中该物料的不含税金额（出入库数量与采购单据不同时按比例） */
    private static BigDecimal tradeAmount(CostEvent row, BigDecimal qty) {
        BigDecimal net = row.tradeNet();
        BigDecimal tradeQty = row.tradeQty();
        if (tradeQty.signum() == 0 || tradeQty.compareTo(qty) == 0) {
            return money(net);
        }
        return money(net.multiply(qty).divide(tradeQty, RATIO_SCALE, RoundingMode.HALF_UP));
    }

    /** 先进先出的期初批次：上期结存批次与上期期末一致时沿用，否则（首次使用先进先出等）以上期期末为一个批次 */
    private List<FifoValuation.Layer> openingLayers(Long m, FinMaterialCost c) {
        if (carriedLayers(m, c)) {
            return src.getPrevLayers().get(m).stream().map(l -> new FifoValuation.Layer(l.getInDate(), l.getQty(), l.getAmount(), l.getWoId(), l.getOrderId(), l.getOrderItemId())).toList();
        }
        if (c.getOpenQty().signum() == 0 && c.getOpenAmount().signum() == 0) {
            return List.of();
        }
        return List.of(new FifoValuation.Layer(firstDay(period).minusDays(1), c.getOpenQty(), c.getOpenAmount(), null));
    }

    private boolean carriedLayers(Long m, FinMaterialCost c) {
        List<FinCostLayer> layers = src.getPrevLayers().getOrDefault(m, List.of());
        return !layers.isEmpty() && Decimals.sum(layers, FinCostLayer::getQty).compareTo(c.getOpenQty()) == 0
                && Decimals.sum(layers, FinCostLayer::getAmount).compareTo(c.getOpenAmount()) == 0;
    }

    private CostMethod method(Long m) {
        CostMaterial info = src.getMaterials().get(m);
        return info == null || info.costMethod() == null ? CostMethod.WEIGHTED : info.costMethod();
    }

    /** 有出库但单价为 0 的物料（没有期初、采购、生产金额），提示补录存货期初 */
    private List<String> zeroCostWarnings() {
        return materials.values().stream()
                .filter(c -> c.getUnitCost().signum() == 0
                        && (c.getIssueQty().signum() > 0 || c.getSalesQty().signum() > 0 || c.getOtherOutQty().signum() > 0))
                .map(c -> {
                    CostMaterial m = src.getMaterials().get(c.getMaterialId());
                    return m == null ? String.valueOf(c.getMaterialId()) : m.code() + " " + m.name();
                })
                .toList();
    }

    /** 上期单价；没有上期单价时取物料的参考成本价 */
    private BigDecimal lastUnitCost(Long m) {
        FinMaterialCost p = src.getPrev().get(m);
        if (p != null && p.getUnitCost() != null && p.getUnitCost().signum() > 0) {
            return p.getUnitCost();
        }
        return src.getRefCosts().getOrDefault(m, p != null ? p.getUnitCost() : BigDecimal.ZERO);
    }

    /** 拓扑排序：依赖（下层物料）在前；剩余（有环）按 ID 顺序追加 */
    static List<Long> topoOrder(Collection<Long> all, Map<Long, Set<Long>> deps) {
        Map<Long, Integer> indegree = new HashMap<>();
        Map<Long, List<Long>> users = new HashMap<>();
        for (Long m : all) {
            indegree.putIfAbsent(m, 0);
        }
        deps.forEach((product, children) -> children.forEach(child -> {
            if (indegree.containsKey(child) && indegree.containsKey(product)) {
                indegree.merge(product, 1, Integer::sum);
                users.computeIfAbsent(child, k -> new ArrayList<>()).add(product);
            }
        }));
        Deque<Long> queue = new ArrayDeque<>(new TreeSet<>(indegree.entrySet().stream()
                .filter(e -> e.getValue() == 0).map(Map.Entry::getKey).toList()));
        List<Long> order = new ArrayList<>();
        while (!queue.isEmpty()) {
            Long m = queue.poll();
            order.add(m);
            for (Long u : users.getOrDefault(m, List.of())) {
                if (indegree.merge(u, -1, Integer::sum) == 0) {
                    queue.add(u);
                }
            }
        }
        new TreeSet<>(all).stream().filter(m -> !order.contains(m)).forEach(order::add);
        return order;
    }

    private static boolean isEmpty(FinMaterialCost c) {
        // 净数量为零也可能有成本调整，必须保留金额用于物料勾稽及凭证结转。
        return c.getOpenQty().signum() == 0 && c.getOpenAmount().signum() == 0
                && c.getPurchaseQty().signum() == 0 && c.getPurchaseAmount().signum() == 0
                && c.getMakeQty().signum() == 0 && c.getMakeAmount().signum() == 0
                && c.getOtherInQty().signum() == 0 && c.getOtherInAmount().signum() == 0
                && c.getIssueQty().signum() == 0 && c.getIssueAmount().signum() == 0
                && c.getSalesQty().signum() == 0 && c.getSalesAmount().signum() == 0
                && c.getOtherOutQty().signum() == 0 && c.getOtherOutAmount().signum() == 0
                && c.getCloseQty().signum() == 0 && c.getCloseAmount().signum() == 0;
    }
}
