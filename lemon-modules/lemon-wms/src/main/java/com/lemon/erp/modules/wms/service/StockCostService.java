package com.lemon.erp.modules.wms.service;

import com.lemon.erp.common.util.Decimals;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.data.ConcurrentInsert;
import com.lemon.erp.modules.wms.dto.StockFlowView;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.entity.WmsMaterialCost;
import com.lemon.erp.modules.wms.entity.WmsWarehouse;
import com.lemon.erp.modules.wms.mapper.WmsMaterialCostMapper;
import com.lemon.erp.modules.wms.mapper.WmsMaterialMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockDocItemMapper;
import com.lemon.erp.modules.wms.mapper.WmsStockFlowMapper;
import com.lemon.erp.modules.wms.mapper.WmsWarehouseMapper;
import com.lemon.erp.modules.wms.model.MovingAverage;
import com.lemon.erp.modules.wms.model.StockBizType;
import com.lemon.erp.modules.wms.model.StockChange;
import com.lemon.erp.modules.wms.model.StockDocType;
import com.lemon.erp.modules.wms.model.WarehouseType;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 实时库存成本（移动加权平均，按物料、全公司不分仓库）：在 {@link StockService#apply} 的事务中，
 * 按物料 ID 顺序加行锁后随库存变动更新，并给每条流水计价。供应商寄售仓的库存属于供应商，不计价。
 * <ul>
 *   <li>入库按 {@link StockChange#unitCost()} 计价（采购入库的不含税单价、其他入库填写的成本价、销售退货的原出库成本等），没有时按当前均价</li>
 *   <li>出库按当前均价（采购退货按退货单价）；调拨（含在途）不改变数量和均价，在途调拨收货按调出时的成本计价；盘盈按填写的成本价（为空按当前均价），盘亏按当前均价</li>
 *   <li>物料还没有成本记录时初始化：数量 = 当前计价的库存合计，单价 = 参考成本价</li>
 * </ul>
 * 财务月末的成本核算（fin 模块）另行按物料的计价方法计算，用于记账，不使用这里的结果。
 */
@Service
@RequiredArgsConstructor
public class StockCostService {

    /** 计算舍入误差时均价保留的小数位 */
    private static final int UNIT_SCALE = 14;
    private static final int ROUNDING_SCALE = 8;

    private final ConcurrentInsert concurrentInsert;
    private final WmsMaterialCostMapper costMapper;
    private final WmsMaterialMapper materialMapper;
    private final WmsWarehouseMapper warehouseMapper;
    private final WmsStockFlowMapper flowMapper;
    private final WmsStockDocItemMapper docItemMapper;

    /** 数量、成本金额合计（与流水同号：入库为正、出库为负） */
    public record CostSum(BigDecimal qty, BigDecimal amount) {
        /** 单价 = 金额 / 数量，数量为 0 时为空 */
        public BigDecimal unitCost() {
            return qty.signum() == 0 ? null : amount.divide(qty, MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP);
        }
    }

    /**
     * 一条流水的计价，不计价（供应商寄售仓）时为 {@link #NONE}
     *
     * @param rounding 调拨的舍入误差：成本金额 − 数量 × 未舍入的均价，其他业务为空
     */
    public record Priced(BigDecimal unitCost, BigDecimal amount, BigDecimal rounding) {
        public static final Priced NONE = new Priced(null, null, null);

        Priced(BigDecimal unitCost, BigDecimal amount) {
            this(unitCost, amount, null);
        }
    }

    /**
     * 给库存变动计价并更新物料成本，必须在库存变动之前调用（初始化取的是变动前的库存）
     *
     * @return 与 changes 一一对应的计价
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Priced> price(StockBizType bizType, List<StockChange> changes, Map<Long, WmsMaterial> materials) {
        return price(bizType, changes, materials, true);
    }

    /** 只读模拟领料。按实际库位和批次逐笔试算，保留计价仓、分笔舍入和最后一笔转出余额的规则。 */
    public BigDecimal estimateIssue(List<StockChange> changes) {
        List<StockChange> sorted = StockChange.inPostingOrder(changes);
        if (sorted.isEmpty()) {
            return BigDecimal.ZERO;
        }
        Set<Long> ids = sorted.stream().map(StockChange::materialId).collect(Collectors.toSet());
        Map<Long, WmsMaterial> materials = materialMapper.selectByIds(ids).stream()
                .collect(Collectors.toMap(WmsMaterial::getId, Function.identity()));
        return price(StockBizType.OUT, sorted, materials, false).stream().map(Priced::amount)
                .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
    }

    private List<Priced> price(StockBizType bizType, List<StockChange> changes, Map<Long, WmsMaterial> materials, boolean persist) {
        Set<Long> unvalued = unvaluedWarehouses(changes.stream().map(StockChange::warehouseId).collect(Collectors.toSet()));
        List<Priced> result = new ArrayList<>(changes.size());
        Set<Long> materialIds = changes.stream().filter(c -> !unvalued.contains(c.warehouseId()))
                .map(StockChange::materialId).collect(Collectors.toCollection(TreeSet::new));
        if (materialIds.isEmpty()) {
            changes.forEach(c -> result.add(Priced.NONE));
            return result;
        }
        Map<Long, WmsMaterialCost> rows = costRows(materialIds, materials, persist);
        Map<Long, MovingAverage.State> states = new HashMap<>();
        rows.forEach((id, r) -> states.put(id, new MovingAverage.State(r.getQty(), r.getAmount(), r.getUnitCost())));
        Set<Long> changed = new HashSet<>();
        Map<StockChange, BigDecimal> transfers = bizType == StockBizType.TRANSFER
                ? transferAmounts(changes.stream().filter(c -> !unvalued.contains(c.warehouseId())).toList(), states, materials) : Map.of();
        for (StockChange c : changes) {
            if (unvalued.contains(c.warehouseId())) {
                result.add(Priced.NONE);
                continue;
            }
            WmsMaterial material = materials.get(c.materialId());
            BigDecimal refCost = material == null ? null : material.getRefCost();
            MovingAverage.State state = states.get(c.materialId());
            // 调拨（含在途调拨的调出、收货）只是存放位置变化，不改变全公司的数量和均价：按均价计价，
            // 在途调拨收货按调出时的成本单价（由调用方传入），调出、调入金额相抵
            if (bizType == StockBizType.TRANSFER) {
                BigDecimal avg = (c.increase() || c.costAmount() != null) && c.unitCost() != null ? c.unitCost() : exactAverage(state, refCost);
                // 分次验收、退回时由调用方按累计数量分摊调出金额，合计与调出相抵；冲销按原调拨的金额
                BigDecimal amount = c.costAmount() != null ? c.costAmount()
                        : transfers.getOrDefault(c, MovingAverage.value(c.qty().abs(), avg));
                BigDecimal signed = c.increase() ? amount : amount.negate();
                result.add(new Priced(avg.setScale(MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP), signed,
                        signed.subtract(c.qty().multiply(avg)).setScale(ROUNDING_SCALE, RoundingMode.HALF_UP)));
                continue;
            }
            // 出入库按指定单价（为空按均价）；盘盈按填写的成本价，盘亏按均价
            BigDecimal specified = bizType == StockBizType.IN || bizType == StockBizType.OUT
                    || bizType == StockBizType.CHECK && c.increase() ? c.unitCost() : null;
            MovingAverage.Result r = MovingAverage.apply(state, c.qty(), specified, refCost, c.costAmount());
            states.put(c.materialId(), r.next());
            changed.add(c.materialId());
            result.add(new Priced(r.unitCost(), r.amount()));
        }
        if (!persist) {
            return result;
        }
        for (Long id : changed) {
            MovingAverage.State s = states.get(id);
            costMapper.updateCost(rows.get(id).getId(), s.qty(), s.amount(), s.unitCost());
        }
        return result;
    }

    /**
     * 各物料的当前均价（只读，不加锁）：有成本记录时取记录的单价（数量为 0 且没有单价时取参考成本价），没有记录时取参考成本价
     */
    public Map<Long, BigDecimal> unitCosts(Collection<Long> materialIds) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (materialIds.isEmpty()) {
            return map;
        }
        Map<Long, WmsMaterialCost> rows = costMapper.selectList(Wrappers.<WmsMaterialCost>lambdaQuery()
                .in(WmsMaterialCost::getMaterialId, materialIds)).stream()
                .collect(Collectors.toMap(WmsMaterialCost::getMaterialId, Function.identity()));
        for (WmsMaterial m : materialMapper.selectByIds(materialIds)) {
            WmsMaterialCost r = rows.get(m.getId());
            MovingAverage.State s = r == null ? MovingAverage.State.EMPTY : new MovingAverage.State(r.getQty(), r.getAmount(), r.getUnitCost());
            map.put(m.getId(), MovingAverage.average(s, m.getRefCost()));
        }
        return map;
    }

    /**
     * 单据各物料的实际成本单价（成本金额合计 / 数量合计），用于退货、冲销按原单成本计价；没有计价的物料不在结果中
     *
     * @param kind   入库 / 出库 / 调拨 / 盘点
     * @param docIds 出入库单 ID（盘点为盘点单 ID）
     */
    public Map<Long, BigDecimal> docUnitCosts(StockBizType kind, Collection<Long> docIds) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (docIds.isEmpty()) {
            return map;
        }
        for (Map<String, Object> row : flowMapper.selectDocCosts(kind, docIds)) {
            BigDecimal qty = new BigDecimal(row.get("qty").toString());
            if (qty.signum() != 0 && row.get("amount") != null) {
                map.put(((Number) row.get("materialId")).longValue(),
                        new BigDecimal(row.get("amount").toString()).divide(qty, MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP));
            }
        }
        return map;
    }

    /**
     * 冲销的变动按原单对应流水的实际金额计价（含之后追加的成本），不用各批次合并后的六位均价反算
     *
     * @param changes 与原流水数量相反的变动
     */
    public List<StockChange> withOriginalAmounts(StockBizType kind, Long docId, List<StockChange> changes) {
        List<StockFlowView> flows = new ArrayList<>(flowMapper.selectDocFlows(kind, docId));
        List<StockChange> result = new ArrayList<>(changes.size());
        for (StockChange c : changes) {
            List<StockFlowView> slot = flows.stream().filter(f -> f.getMaterialId().equals(c.materialId()) && f.getWarehouseId().equals(c.warehouseId())
                    && f.getLocationId() == c.locationId() && f.getBatchNo().equals(c.batchNo())).toList();
            // 在途调拨分次验收的，同一位置有多条流水
            List<StockFlowView> matched = slot.stream().filter(f -> f.getQty().negate().compareTo(c.qty()) == 0).findFirst().map(List::of)
                    .orElseGet(() -> Decimals.sum(slot, StockFlowView::getQty).negate().compareTo(c.qty()) == 0 ? slot : List.of());
            flows.removeAll(matched);
            if (matched.isEmpty() || matched.stream().anyMatch(f -> f.getCostAmount() == null)) {
                result.add(c);
                continue;
            }
            BigDecimal amount = Decimals.sum(matched, StockFlowView::getCostAmount).abs();
            // 调拨保留原来未舍入的均价，原调出和冲销的舍入误差相抵
            BigDecimal unit = kind == StockBizType.TRANSFER ? exactUnit(matched)
                    : amount.divide(c.qty().abs(), MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP);
            result.add(c.withCost(unit,
                    c.bizPrice(), c.partnerId(), c.partnerName()).withCostAmount(amount));
        }
        return result;
    }

    /**
     * 单据各物料已计价流水的数量、成本金额合计（与流水同号），用于按工单实际领料成本计算完工入库成本
     *
     * @param kind   入库 / 出库
     * @param docIds 出入库单 ID
     */
    public Map<Long, CostSum> docCosts(StockBizType kind, Collection<Long> docIds) {
        return docIds.isEmpty() ? new HashMap<>() : toSums(flowMapper.selectDocCosts(kind, docIds));
    }

    /**
     * 按来源单号汇总某类出入库单各物料已计价流水的数量、成本金额合计（与流水同号），如委外订单的委外发料
     */
    public Map<Long, CostSum> sourceCosts(StockDocType type, String sourceNo) {
        return toSums(flowMapper.selectSourceCosts(type.kind(), type.name(), sourceNo));
    }

    private static Map<Long, CostSum> toSums(List<Map<String, Object>> rows) {
        Map<Long, CostSum> map = new HashMap<>();
        for (Map<String, Object> row : rows) {
            if (row.get("amount") != null) {
                map.put(((Number) row.get("materialId")).longValue(),
                        new CostSum(new BigDecimal(row.get("qty").toString()), new BigDecimal(row.get("amount").toString())));
            }
        }
        return map;
    }

    /**
     * 给已确认单据的物料追加成本（委外件收货追加核销的子件成本，委外件退货冲回），在同一事务中更新物料的实时成本、
     * 该单据该物料流水的成本单价和金额（按数量分摊，最后一条取尾差）以及单据明细的成本单价。
     * 库存金额、入库单该物料的成本都不会被减成负数：超出部分不追加；物料已没有库存时不追加
     *
     * @param extra 物料 ID → 追加的成本金额，与库存金额同向（入库单为正数增加，出库单为负数表示多转出）
     * @return 物料 ID → 实际追加的金额（被上述规则限制后），没有追加的物料不在结果中
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<Long, BigDecimal> addCost(StockBizType kind, Long docId, Map<Long, BigDecimal> extra) {
        Map<Long, BigDecimal> applied = new HashMap<>();
        Set<Long> ids = extra.entrySet().stream().filter(e -> e.getValue() != null && e.getValue().signum() != 0)
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));
        if (ids.isEmpty()) {
            return applied;
        }
        Map<Long, List<StockFlowView>> flows = flowMapper.selectPricedFlows(kind, docId, ids).stream()
                .collect(Collectors.groupingBy(StockFlowView::getMaterialId));
        ids.retainAll(flows.keySet());
        if (ids.isEmpty()) {
            return applied;
        }
        Map<Long, WmsMaterialCost> rows = costMapper.selectForUpdate(ids).stream()
                .collect(Collectors.toMap(WmsMaterialCost::getMaterialId, Function.identity()));
        for (Long id : ids) {
            WmsMaterialCost row = rows.get(id);
            if (row == null || row.getQty().signum() <= 0) {
                continue;
            }
            BigDecimal delta = extra.get(id).setScale(2, RoundingMode.HALF_UP).max(row.getAmount().negate());
            if (kind == StockBizType.IN && delta.signum() < 0) {
                // 入库单最多冲减到零，由调用方把余额冲减到更早的入库单
                delta = delta.max(Decimals.sum(flows.get(id), StockFlowView::getCostAmount).max(BigDecimal.ZERO).negate());
            }
            if (delta.signum() == 0) {
                continue;
            }
            applied.put(id, delta);
            BigDecimal amount = row.getAmount().add(delta);
            costMapper.updateCost(row.getId(), row.getQty(), amount,
                    amount.divide(row.getQty(), MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP));
            List<StockFlowView> list = flows.get(id);
            int sign = delta.signum();
            // 增加成本按数量分摊；冲减按各条流水的金额分摊，不会减成负数
            boolean reduce = list.stream().allMatch(f -> f.getCostAmount().signum() * sign <= 0)
                    && list.stream().anyMatch(f -> f.getCostAmount().signum() != 0);
            List<BigDecimal> shares = Decimals.allocate(delta, list.stream().map(f -> (reduce ? f.getCostAmount() : f.getQty()).abs()).toList());
            BigDecimal docQty = BigDecimal.ZERO;
            BigDecimal docAmount = BigDecimal.ZERO;
            for (int i = 0; i < list.size(); i++) {
                StockFlowView f = list.get(i);
                BigDecimal share = shares.get(i);
                // 流水金额与数量同号：入库流水加上追加额，出库流水（负数）加上负的追加额
                BigDecimal flowAmount = f.getCostAmount().add(share);
                flowMapper.updateFlowCost(f.getId(), flowAmount.divide(f.getQty(), MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP),
                        flowAmount);
                docQty = docQty.add(f.getQty().abs());
                docAmount = docAmount.add(flowAmount.abs());
            }
            docItemMapper.updateCostPrice(docId, id, docAmount.divide(docQty, MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP));
        }
        return applied;
    }

    /** 单据全部流水的库存位置和成本金额，按发生顺序 */
    public List<StockFlowView> docFlows(StockBizType kind, Long docId) {
        return flowMapper.selectDocFlows(kind, docId);
    }

    /** 在途调拨各物料调出流水的成本单价（调出时的均价），收货时按此计价；没有计价的物料不在结果中 */
    public Map<Long, BigDecimal> transferOutCosts(Long docId, Collection<Long> materialIds) {
        Map<Long, BigDecimal> map = new HashMap<>();
        if (materialIds.isEmpty()) {
            return map;
        }
        for (StockFlowView f : flowMapper.selectPricedFlows(StockBizType.TRANSFER, docId, materialIds)) {
            if (f.getQty().signum() < 0 && f.getCostPrice() != null) {
                map.putIfAbsent(f.getMaterialId(), f.getCostPrice());
            }
        }
        return map;
    }

    /** 同 {@link #transferOutCosts}，未舍入的均价，用于记录调入流水的舍入误差 */
    public Map<Long, BigDecimal> transferOutUnits(Long docId, Collection<Long> materialIds) {
        return materialIds.isEmpty() ? Map.of() : flowMapper.selectPricedFlows(StockBizType.TRANSFER, docId, materialIds).stream()
                .filter(f -> f.getQty().signum() < 0)
                .collect(Collectors.groupingBy(StockFlowView::getMaterialId, Collectors.collectingAndThen(Collectors.toList(), StockCostService::exactUnit)));
    }

    /** 流水计价时未舍入的均价 = (成本金额 − 舍入误差) / 数量。升级前的流水没有记录误差，按记录的单价 */
    private static BigDecimal exactUnit(List<StockFlowView> flows) {
        BigDecimal qty = Decimals.sum(flows, StockFlowView::getQty);
        if (qty.signum() == 0 || flows.stream().anyMatch(f -> f.getCostRounding() == null)) {
            BigDecimal price = flows.get(0).getCostPrice();
            return price != null || qty.signum() == 0 ? price : Decimals.sum(flows, StockFlowView::getCostAmount).divide(qty, UNIT_SCALE, RoundingMode.HALF_UP);
        }
        return Decimals.sum(flows, f -> f.getCostAmount().subtract(f.getCostRounding())).divide(qty, UNIT_SCALE, RoundingMode.HALF_UP);
    }

    /** 未舍入到 6 位小数的当前均价 */
    private static BigDecimal exactAverage(MovingAverage.State s, BigDecimal refCost) {
        return s.qty().signum() > 0 && s.amount().signum() >= 0 ? s.amount().divide(s.qty(), UNIT_SCALE, RoundingMode.HALF_UP)
                : MovingAverage.average(s, refCost);
    }

    /** 物料当前的计价数量（全公司，不含供应商寄售仓），没有成本记录时为 0 */
    public BigDecimal valuedQty(Long materialId) {
        WmsMaterialCost row = costMapper.selectOne(Wrappers.<WmsMaterialCost>lambdaQuery()
                .select(WmsMaterialCost::getQty).eq(WmsMaterialCost::getMaterialId, materialId));
        return row == null || row.getQty() == null ? BigDecimal.ZERO : row.getQty();
    }

    /** 单据的成本金额合计（绝对值），组装时成套件的成本 = 子件出库成本合计 */
    public BigDecimal docAmount(StockBizType kind, Long docId) {
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> row : flowMapper.selectDocCosts(kind, List.of(docId))) {
            if (row.get("amount") != null) {
                sum = sum.add(new BigDecimal(row.get("amount").toString()).abs());
            }
        }
        return sum;
    }

    /** 不计价的仓库：供应商寄售仓 */
    public Set<Long> unvaluedWarehouses(Collection<Long> warehouseIds) {
        if (warehouseIds.isEmpty()) {
            return Set.of();
        }
        return warehouseMapper.selectByIds(warehouseIds).stream().filter(w -> w.getType() == WarehouseType.CONSIGN_IN)
                .map(WmsWarehouse::getId).collect(Collectors.toSet());
    }

    /**
     * 调拨按均价计价的金额：先按各物料本次调出（调入）的总数量算出总额，再按累计数量分摊到各批次、库位，
     * 不逐行舍入。全部调出时正好等于账面结存金额。分多张单调出的，之前各单的舍入误差由 {@link #carryRounding} 结转
     */
    private Map<StockChange, BigDecimal> transferAmounts(List<StockChange> changes, Map<Long, MovingAverage.State> states,
                                                                Map<Long, WmsMaterial> materials) {
        record Group(Long materialId, boolean increase) {}
        Map<StockChange, BigDecimal> result = new IdentityHashMap<>();
        Map<Long, QtyAmount> dispatched = new HashMap<>();
        changes.stream().filter(c -> c.costAmount() == null && (!c.increase() || c.unitCost() == null))
                .sorted(Comparator.comparing(StockChange::increase))
                .collect(Collectors.groupingBy(c -> new Group(c.materialId(), c.increase()), LinkedHashMap::new, Collectors.toList()))
                .forEach((group, rows) -> {
                    WmsMaterial m = materials.get(group.materialId());
                    MovingAverage.State state = states.get(group.materialId());
                    BigDecimal qty = Decimals.sum(rows, c -> c.qty().abs());
                    BigDecimal total = MovingAverage.portion(state, qty, m == null ? null : m.getRefCost());
                    QtyAmount out = dispatched.get(group.materialId());
                    if (!group.increase()) {
                        total = carryRounding(rows, qty, total, state);
                        dispatched.put(group.materialId(), new QtyAmount(qty, total));
                    } else if (out != null && out.qty().compareTo(qty) == 0) {
                        // 同一张单调入的金额等于调出的金额
                        total = out.amount();
                    }
                    BigDecimal done = BigDecimal.ZERO;
                    BigDecimal given = BigDecimal.ZERO;
                    for (StockChange c : rows) {
                        done = done.add(c.qty().abs());
                        BigDecimal upTo = total.multiply(done).divide(qty, 2, RoundingMode.HALF_UP);
                        result.put(c, upTo.subtract(given));
                        given = upTo;
                    }
                });
        return result;
    }

    private record QtyAmount(BigDecimal qty, BigDecimal amount) {
    }

    /**
     * 调拨不改变全公司的结存，每张单都按同一均价计价并舍入到分。把该仓以前调拨流水记录的舍入误差（{@link Priced#rounding}）
     * 计入本次再舍入，分几张单调出与一张单的合计一致，调空时不留尾差。入库价与均价不同形成的差额不是舍入误差，不受影响
     */
    private BigDecimal carryRounding(List<StockChange> rows, BigDecimal qty, BigDecimal total, MovingAverage.State state) {
        List<Long> warehouses = rows.stream().map(StockChange::warehouseId).distinct().toList();
        if (warehouses.size() != 1 || state.qty().signum() <= 0 || state.amount().signum() < 0 || qty.compareTo(state.qty()) > 0) {
            return total;
        }
        BigDecimal rounding = flowMapper.sumTransferRounding(rows.get(0).materialId(), warehouses.get(0));
        return rounding.signum() == 0 ? total : state.amount().multiply(qty).divide(state.qty(), UNIT_SCALE, RoundingMode.HALF_UP).add(rounding)
                .setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
    }

    /** 过账按物料 ID 顺序加锁，预览只在内存中初始化缺失的成本记录 */
    private Map<Long, WmsMaterialCost> costRows(Set<Long> materialIds, Map<Long, WmsMaterial> materials, boolean persist) {
        // 先普通读已有物料键，避免首次入库时对缺失行加间隙锁。只使用加锁后读到的成本。
        // 快照中缺失的键由下方唯一键插入和冲突后的锁定读处理。
        var query = Wrappers.<WmsMaterialCost>lambdaQuery().in(WmsMaterialCost::getMaterialId, materialIds);
        List<WmsMaterialCost> existing;
        if (persist) {
            List<Long> known = costMapper.selectList(query.select(WmsMaterialCost::getMaterialId)).stream()
                    .map(WmsMaterialCost::getMaterialId).toList();
            existing = known.isEmpty() ? List.of() : costMapper.selectForUpdate(known);
        } else {
            existing = costMapper.selectList(query);
        }
        Map<Long, WmsMaterialCost> rows = existing.stream()
                .collect(Collectors.toMap(WmsMaterialCost::getMaterialId, Function.identity()));
        List<Long> missing = materialIds.stream().filter(id -> !rows.containsKey(id)).toList();
        if (missing.isEmpty()) {
            return rows;
        }
        Map<Long, BigDecimal> stock = new HashMap<>();
        costMapper.selectValuedQty(missing).forEach(r -> stock.put(((Number) r.get("materialId")).longValue(),
                new BigDecimal(r.get("qty").toString())));
        for (Long id : missing) {
            WmsMaterial m = materials.get(id);
            BigDecimal ref = m == null || m.getRefCost() == null ? BigDecimal.ZERO : m.getRefCost();
            BigDecimal qty = stock.getOrDefault(id, BigDecimal.ZERO);
            WmsMaterialCost row = new WmsMaterialCost();
            row.setMaterialId(id);
            row.setQty(qty);
            row.setAmount(qty.signum() > 0 ? MovingAverage.value(qty, ref) : BigDecimal.ZERO);
            row.setUnitCost(ref.setScale(MovingAverage.PRICE_SCALE, RoundingMode.HALF_UP));
            if (!persist) {
                rows.put(id, row);
                continue;
            }
            try {
                concurrentInsert.execute(row, costMapper::insert);
            } catch (DuplicateKeyException e) {
                // 并发确认的另一张单据刚好初始化了同一物料，下面重新加锁读取
            }
        }
        if (persist) {
            costMapper.selectForUpdate(missing).forEach(r -> rows.put(r.getMaterialId(), r));
        }
        return rows;
    }
}
