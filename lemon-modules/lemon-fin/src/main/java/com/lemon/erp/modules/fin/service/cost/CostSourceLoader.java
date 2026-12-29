package com.lemon.erp.modules.fin.service.cost;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.entity.FinCostLayer;
import com.lemon.erp.modules.fin.entity.FinMaterialCost;
import com.lemon.erp.modules.fin.entity.FinWoCost;
import com.lemon.erp.modules.fin.entity.FinWoMaterialCost;
import com.lemon.erp.modules.fin.mapper.FinConsumableUseMapper;
import com.lemon.erp.modules.fin.mapper.FinCostLayerMapper;
import com.lemon.erp.modules.fin.mapper.FinCostSourceMapper;
import com.lemon.erp.modules.fin.mapper.FinMaterialCostMapper;
import com.lemon.erp.modules.fin.mapper.FinWoCostMapper;
import com.lemon.erp.modules.fin.mapper.FinWoMaterialCostMapper;
import com.lemon.erp.modules.fin.service.cost.CostRows.AssemblyRow;
import com.lemon.erp.modules.fin.service.cost.CostRows.ConsumeRow;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostEvent;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostMaterial;
import com.lemon.erp.modules.fin.service.cost.CostRows.IoCategoryMovement;
import com.lemon.erp.modules.fin.service.cost.CostRows.OutsourceConsumption;
import com.lemon.erp.modules.fin.service.cost.CostRows.ReportCost;
import com.lemon.erp.modules.fin.service.cost.CostRows.PriorIssue;
import com.lemon.erp.modules.fin.service.cost.CostRows.StockMovement;
import com.lemon.erp.modules.fin.service.cost.CostRows.TradePart;
import com.lemon.erp.modules.fin.service.cost.CostRows.TradeSum;
import com.lemon.erp.modules.fin.service.cost.CostRows.WoDocSum;
import com.lemon.erp.modules.fin.service.cost.CostRows.WoReport;
import com.lemon.erp.modules.fin.service.cost.CostRows.WorkOrderInfo;
import com.lemon.erp.modules.mes.model.WoDocKind;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.model.AssemblyKind;
import com.lemon.erp.modules.wms.model.CostMethod;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.fin.model.FinConstants.firstDay;
import static com.lemon.erp.modules.fin.model.FinConstants.lastDay;
import static com.lemon.erp.modules.fin.model.FinConstants.periodOf;
import static com.lemon.erp.modules.fin.model.FinConstants.previous;

/**
 * 读取一个期间成本核算的输入数据（{@link CostSource}）：上期成本结果、仓库流水、采购销售、工单、组装拆卸、委外核销、低值易耗品领用。
 * 数量取仓库流水（按单据业务日期归属期间，不含调拨），销售按仓库出库类型统计；采购金额取采购入库 / 退货的不含税金额。
 * 查询结果（Map）在这里转为 {@link CostRows} 中的强类型行
 */
@Component
@RequiredArgsConstructor
public class CostSourceLoader {

    private final FinCostSourceMapper sourceMapper;
    private final FinMaterialCostMapper materialCostMapper;
    private final FinWoCostMapper woCostMapper;
    private final FinWoMaterialCostMapper woMaterialMapper;
    private final FinCostLayerMapper layerMapper;
    private final FinConsumableUseMapper consumableMapper;
    private final WmsMaterialService materialService;

    public CostSource load(int period) {
        LocalDate begin = firstDay(period);
        LocalDate end = lastDay(period);
        CostSource src = new CostSource(period);
        for (Map<String, Object> row : sourceMapper.selectRefCosts()) {
            src.addRefCost(id(row, "materialId"), dec(row, "refCost"));
        }
        int prevPeriod = previous(period);
        materialCostMapper.selectList(Wrappers.<FinMaterialCost>lambdaQuery().eq(FinMaterialCost::getPeriod, prevPeriod))
                .forEach(src::addPrev);
        woCostMapper.selectList(Wrappers.<FinWoCost>lambdaQuery().eq(FinWoCost::getPeriod, prevPeriod))
                .forEach(src::addPrevWo);
        // 上期没有核算：期初数量取本期之前的全部流水，金额按 0（首次核算）
        if (src.getPrev().isEmpty()) {
            for (Map<String, Object> row : sourceMapper.selectStockMovements(null, begin.minusDays(1))) {
                src.addOpeningMovement(stockMovement(row));
            }
        }
        for (Map<String, Object> row : sourceMapper.selectStockMovements(begin, end)) {
            src.addMovement(stockMovement(row));
        }
        for (Map<String, Object> row : sourceMapper.selectProjectMovements(begin, end)) {
            src.addProjectMovement(id(row, "materialId"), id(row, "projectId"), dec(row, "qty"));
        }
        for (Map<String, Object> row : consumableMapper.selectForCost(begin, end)) {
            src.addConsume(new ConsumeRow(id(row, "materialId"), idOrNull(row, "deptId"), idOrNull(row, "accountId"), dec(row, "qty")));
        }
        for (Map<String, Object> row : sourceMapper.selectIoCategoryMovements(begin, end)) {
            src.addIoCategory(new IoCategoryMovement(id(row, "materialId"), enumOf(StockBizType.class, row.get("kind")),
                    (String) row.get("ioCategory"), dec(row, "qty")));
        }
        for (Map<String, Object> row : sourceMapper.selectTradeSums(begin, end)) {
            src.addTrade(new TradeSum(id(row, "materialId"), enumOf(TradeKind.class, row.get("kind")), dec(row, "qty"), dec(row, "net")));
        }
        for (Map<String, Object> row : sourceMapper.selectPurchaseAdjusts(begin, end)) {
            src.addPurchaseAdjust(id(row, "materialId"), dec(row, "net"));
        }
        for (Map<String, Object> row : sourceMapper.selectAssemblies(begin, end)) {
            src.addAssembly(new AssemblyRow((String) row.get("assemblyNo"), enumOf(AssemblyKind.class, row.get("kind")),
                    id(row, "productId"), dec(row, "qty"), id(row, "partId"), dec(row, "partQty")));
        }
        for (Map<String, Object> row : sourceMapper.selectOutsourceConsumption(begin, end)) {
            src.addOutsourceConsumption(new OutsourceConsumption(id(row, "productId"), id(row, "materialId"), dec(row, "qty")));
        }
        for (Map<String, Object> row : sourceMapper.selectWoDocSums(begin, end)) {
            src.addWoDoc(new WoDocSum(id(row, "woId"), id(row, "materialId"), enumOf(WoDocKind.class, row.get("kind")), dec(row, "qty")));
        }
        for (Map<String, Object> row : sourceMapper.selectReportCosts(begin, end)) {
            src.addReport(new ReportCost(id(row, "woId"), new WoReport(dec(row, "hours"), dec(row, "labor"), dec(row, "overhead"), dec(row, "outsource"))));
        }
        Set<Long> woIds = src.activeWoIds();
        if (!woIds.isEmpty()) {
            for (Map<String, Object> row : sourceMapper.selectWorkOrders(new ArrayList<>(woIds), begin, end)) {
                Object closeTime = row.get("closeTime");
                src.addWorkOrder(new WorkOrderInfo(id(row, "id"), id(row, "materialId"), dec(row, "qty"), dec(row, "finishedBefore"),
                        enumOf(WorkOrderStatus.class, row.get("status")), closeTime == null ? null : toLocalDate(closeTime)));
            }
        }
        for (WmsMaterial m : materialService.mapByIds(src.involvedMaterialIds()).values()) {
            src.addMaterial(new CostMaterial(m.getId(), m.getCode(), m.getName(), m.getCategory(), m.getCostMethod()));
        }
        Set<Long> sequenced = src.getMaterials().values().stream()
                .filter(m -> m.costMethod() != null && m.costMethod() != CostMethod.WEIGHTED)
                .map(CostMaterial::id).collect(Collectors.toSet());
        if (!sequenced.isEmpty()) {
            Map<List<Long>, List<TradePart>> parts = new HashMap<>();
            for (Map<String, Object> row : sourceMapper.selectTradeParts(begin, end, sequenced)) {
                parts.computeIfAbsent(List.of(id(row, "docId"), id(row, "materialId")), k -> new ArrayList<>())
                        .add(new TradePart(id(row, "orderItemId"), dec(row, "qty"), dec(row, "net")));
            }
            for (Map<String, Object> row : sourceMapper.selectCostEvents(begin, end, sequenced)) {
                Object tradeNet = row.get("tradeNet");
                Object bizDate = row.get("bizDate");
                src.addEvent(new CostEvent(id(row, "materialId"), bizDate == null ? null : toLocalDate(bizDate), (String) row.get("bizType"),
                        enumOf(StockBizType.class, row.get("docKind")), (String) row.get("sourceNo"), dec(row, "qty"),
                        dec(row, "tradeQty"), tradeNet == null ? null : dec(row, "tradeNet"), idOrNull(row, "woId"),
                        idOrNull(row, "orderId"), idOrNull(row, "issueWoId"), idOrNull(row, "projectId"),
                        tradeNet == null ? List.of() : parts.getOrDefault(List.of(id(row, "docId"), id(row, "materialId")), List.of()),
                        (String) row.get("ioCategory")));
            }
            layerMapper.selectList(Wrappers.<FinCostLayer>lambdaQuery().eq(FinCostLayer::getPeriod, prevPeriod)
                            .in(FinCostLayer::getMaterialId, sequenced).orderByAsc(FinCostLayer::getSeq))
                    .forEach(src::addPrevLayer);
        }
        loadPriorIssues(src, begin);
        List<Long> fifoWos = src.getWorkOrders().values().stream().filter(w -> w.finishedBefore().signum() > 0)
                .filter(w -> src.getMaterials().containsKey(w.materialId())
                        && src.getMaterials().get(w.materialId()).costMethod() == CostMethod.FIFO)
                .map(WorkOrderInfo::id).toList();
        if (!fifoWos.isEmpty()) {
            for (Map<String, Object> row : sourceMapper.selectPriorFinishes(fifoWos, begin)) {
                src.addPriorFinish(id(row, "woId"), toLocalDate(row.get("bizDate")), dec(row, "qty"));
            }
        }
        return src;
    }

    /**
     * 工单此前各物料的净领料和在产品余额，取最近一次核算结转的。升级前核算的没有结转，
     * 按各期间的净领料数量和核算单价还原（与当时计入工单的一致），再按未完工比例估算仍在在产品中的部分
     */
    private void loadPriorIssues(CostSource src, LocalDate begin) {
        Set<Long> woIds = src.getWorkOrders().keySet();
        if (woIds.isEmpty()) {
            return;
        }
        Set<List<Long>> carried = new HashSet<>();
        for (FinWoMaterialCost c : woMaterialMapper.selectLatest(woIds, src.getPeriod())) {
            carried.add(List.of(c.getWoId(), c.getMaterialId()));
            src.addPriorIssue(c.getWoId(), c.getMaterialId(), new PriorIssue(c.getIssuedQty(), c.getIssuedAmount(), c.getWipQty(), c.getWipAmount()));
        }
        // 工单 → 物料 → 期间 → 净数量
        Map<Long, Map<Long, Map<Integer, BigDecimal>>> qtys = new LinkedHashMap<>();
        Set<Integer> periods = new TreeSet<>();
        Set<Long> materialIds = new TreeSet<>();
        for (Map<String, Object> row : sourceMapper.selectPriorIssues(woIds, begin)) {
            Long wo = id(row, "woId");
            Long m = id(row, "materialId");
            if (carried.contains(List.of(wo, m))) {
                continue;
            }
            int period = periodOf(toLocalDate(row.get("bizDate")));
            periods.add(period);
            materialIds.add(m);
            qtys.computeIfAbsent(wo, k -> new LinkedHashMap<>()).computeIfAbsent(m, k -> new HashMap<>())
                    .merge(period, dec(row, "qty"), BigDecimal::add);
        }
        if (qtys.isEmpty()) {
            return;
        }
        Map<List<Long>, BigDecimal> units = new HashMap<>();
        materialCostMapper.selectList(Wrappers.<FinMaterialCost>lambdaQuery()
                        .select(FinMaterialCost::getPeriod, FinMaterialCost::getMaterialId, FinMaterialCost::getUnitCost)
                        .in(FinMaterialCost::getPeriod, periods).in(FinMaterialCost::getMaterialId, materialIds))
                .forEach(c -> units.put(List.of(c.getPeriod().longValue(), c.getMaterialId()), c.getUnitCost()));
        qtys.forEach((woId, byMaterial) -> {
            WorkOrderInfo wo = src.getWorkOrders().get(woId);
            BigDecimal rate = wo.qty().signum() <= 0 ? BigDecimal.ZERO : wo.qty().subtract(wo.finishedBefore()).max(BigDecimal.ZERO)
                    .divide(wo.qty(), 10, RoundingMode.HALF_UP);
            Map<Long, BigDecimal> amounts = new HashMap<>();
            Map<Long, BigDecimal> wip = new LinkedHashMap<>();
            byMaterial.forEach((m, byPeriod) -> {
                BigDecimal amount = BigDecimal.ZERO;
                for (Map.Entry<Integer, BigDecimal> e : byPeriod.entrySet()) {
                    BigDecimal unit = units.get(List.of(e.getKey().longValue(), m));
                    amount = amount == null || unit == null ? null : amount.add(Valuation.money(e.getValue().multiply(unit)));
                }
                if (amount != null) {
                    amounts.put(m, amount);
                    wip.put(m, Valuation.money(amount.max(BigDecimal.ZERO).multiply(rate)));
                }
            });
            FinWoCost prev = src.getPrevWo().get(woId);
            CostCalculator.capTotal(wip, prev == null ? BigDecimal.ZERO : prev.getWipClose());
            byMaterial.forEach((m, byPeriod) -> {
                BigDecimal qty = Decimals.sum(byPeriod.values());
                src.addPriorIssue(woId, m, new PriorIssue(qty, amounts.get(m), qty.multiply(rate).setScale(4, RoundingMode.HALF_UP), wip.get(m)));
            });
        });
    }

    private static StockMovement stockMovement(Map<String, Object> row) {
        return new StockMovement(id(row, "materialId"), (String) row.get("bizType"), dec(row, "inQty"), dec(row, "outQty"));
    }

    private static LocalDate toLocalDate(Object v) {
        if (v instanceof LocalDateTime t) {
            return t.toLocalDate();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toLocalDateTime().toLocalDate();
        }
        return LocalDate.parse(v.toString().substring(0, 10));
    }

    /** 查询结果（Map）中的取值转为枚举，为空时返回 null */
    private static <E extends Enum<E>> E enumOf(Class<E> type, Object value) {
        return value == null ? null : Enum.valueOf(type, value.toString());
    }

    private static Long id(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private static Long idOrNull(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? null : ((Number) v).longValue();
    }

    private static BigDecimal dec(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? BigDecimal.ZERO : new BigDecimal(v.toString());
    }
}
