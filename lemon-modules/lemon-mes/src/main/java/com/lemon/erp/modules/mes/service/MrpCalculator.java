package com.lemon.erp.modules.mes.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.entity.MesBom;
import com.lemon.erp.modules.mes.entity.MesBomItem;
import com.lemon.erp.modules.mes.entity.MesMaterialPlan;
import com.lemon.erp.modules.mes.entity.MesMrpResult;
import com.lemon.erp.modules.mes.model.MrpBucket;
import com.lemon.erp.modules.mes.model.MrpResultStatus;
import com.lemon.erp.modules.mes.model.SupplyType;
import com.lemon.erp.modules.scm.entity.ScmSupplierPrice;
import com.lemon.erp.modules.wms.entity.WmsMaterial;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * MRP 净需求计算（纯计算，不依赖 Spring 和数据库，数据由 {@link MesMrpService} 取好后传入）：
 * <ul>
 *   <li>低层码：物料在 BOM 树中出现的最深层级，超过 {@link #MAX_LEVEL} 层视为循环引用</li>
 *   <li>按低层码（同层按物料编码）逐个计算，上层的建议数量按 BOM（含损耗）展开为下层毛需求，日期为上层的开工 / 下单日期</li>
 *   <li>分时段（{@link MrpBucket}）：同一物料每个有需求的时段一行，按时间顺序滚动：上一行的结余（含按批量多出的数量）留给下一行，
 *       在途只有到货时段不晚于需求时段才可用；库存不够而之后还有在途时，先抵扣这些在途并记为需催交（lateQty），不重复建议，
 *       仍不够的才是净需求。不分时段时所有数据算在一行，需求日期取最早</li>
 *   <li>净需求 = 毛需求 - (在库 + 在途 - 已分配 - 安全库存)，不小于 0；建议数量按批量规则取整
 *       （{@link MesMaterialService#lotSize}）；建议日期 = 需求日期 - 提前期</li>
 *   <li>虚拟件不扣库存、不建议生产，毛需求原样传给子件</li>
 * </ul>
 */
public final class MrpCalculator {

    /** BOM 最大层级，超过视为循环引用 */
    public static final int MAX_LEVEL = 50;

    /** 每行最多记录的需催交单号数 */
    private static final int MAX_LATE_DOCS = 6;

    /** 独立需求：生产计划、销售订单、销售预测 */
    public record Demand(Long materialId, BigDecimal qty, LocalDate dueDate) {
    }

    /**
     * 带日期的数量：在途（预计到货日期、单号）、已分配（用料日期）
     *
     * @param date 为空表示日期未定，从一开始就计入；早于今天的在途视为今天到货
     */
    public record Timed(LocalDate date, BigDecimal qty, String docNo) {
    }

    /** 阶梯价：按建议数量取供货价格 */
    @FunctionalInterface
    public interface PriceResolver {
        BigDecimal price(ScmSupplierPrice price, BigDecimal qty);
    }

    /**
     * 计算所需的数据，均以物料 ID 为键
     *
     * @param children  需要 BOM 的物料 → 默认 BOM 的子件
     * @param boms      需要 BOM 的物料 → 默认 BOM（取 ID、生产提前期）
     * @param planAttrs 物料计划属性（批量规则、提前期），可缺
     * @param materials 物料（编码、安全库存、是否序列号管理）
     * @param scheduled 在途：未完成的采购订单 / 工单
     * @param allocated 已分配：未结束工单未领用的用料
     * @param bucket    时段
     * @param today     运算日期，早于它的需求归入当前时段
     * @param suppliers 采购 / 委外件的默认供货价格（供应商、最小起订量、提前期），可缺
     */
    public record Input(List<Demand> demands, Map<Long, List<MesBomItem>> children, Map<Long, MesBom> boms,
                        Map<Long, MesMaterialPlan> planAttrs, Map<Long, Integer> levels, Map<Long, SupplyType> types,
                        Map<Long, WmsMaterial> materials, Map<Long, BigDecimal> onHand, Map<Long, List<Timed>> scheduled,
                        Map<Long, List<Timed>> allocated, Map<Long, ScmSupplierPrice> suppliers, MrpBucket bucket, LocalDate today) {
    }

    private MrpCalculator() {
    }

    /** 低层码：从各需求物料出发，物料在 BOM 树中出现的最深层级 */
    public static Map<Long, Integer> lowLevelCodes(Collection<Demand> demands, Map<Long, List<MesBomItem>> children) {
        Map<Long, Integer> levels = new HashMap<>();
        demands.forEach(d -> assignLevel(d.materialId(), 0, levels, children));
        return levels;
    }

    /** 各物料的供应方式：设置的属性优先，否则有默认 BOM 为自制、没有为采购 */
    public static Map<Long, SupplyType> supplyTypes(Collection<Long> materialIds, Map<Long, MesMaterialPlan> planAttrs,
                                                    Map<Long, MesBom> boms) {
        Map<Long, SupplyType> types = new HashMap<>();
        materialIds.forEach(id -> types.put(id, MesMaterialService.supplyType(planAttrs.get(id), boms.containsKey(id))));
        return types;
    }

    /**
     * 逐层计算净需求和建议
     *
     * @return 有毛需求的物料的运算结果（按低层码、物料编码、时段排序），未设置运算 ID
     */
    public static List<MesMrpResult> calculate(Input in, PriceResolver pricing) {
        Map<Long, List<Timed>> gross = new HashMap<>();
        in.demands().forEach(d -> addDemand(gross, d.materialId(), d.qty(), d.dueDate()));

        List<Long> ordered = in.levels().keySet().stream()
                .sorted(Comparator.comparing((Long id) -> in.levels().get(id)).thenComparing(id -> in.materials().get(id).getCode()))
                .toList();
        List<MesMrpResult> results = new ArrayList<>();
        for (Long id : ordered) {
            List<Timed> demands = gross.getOrDefault(id, List.of());
            if (Decimals.sum(demands.stream().map(Timed::qty).toList()).signum() <= 0) {
                continue;
            }
            SupplyType type = in.types().get(id);
            MesBom bom = in.boms().get(id);
            List<MesMrpResult> rows = type == SupplyType.PHANTOM ? phantomRows(in, id, demands) : netRows(in, id, demands, pricing);
            for (MesMrpResult r : rows) {
                r.setMaterialId(id);
                r.setLevelNo(in.levels().get(id));
                r.setSupplyType(type);
                r.setBomId(bom == null ? null : bom.getId());
                results.add(r);
                // 自制件、委外件按建议数量展开为下层的毛需求（委外件的子件提供给加工商），需求日期为本层开工 / 下单日期；虚拟件的需求原样传给子件
                BigDecimal qty = type == SupplyType.PHANTOM ? r.getGrossQty() : r.getSuggestQty();
                if (bom != null && qty.signum() > 0) {
                    explode(in.children().getOrDefault(id, List.of()), qty, r.getReleaseDate(), gross);
                }
            }
        }
        return results;
    }

    /** 一个时段内的需求：毛需求、已分配和其中最早的日期 */
    private static final class Segment {
        private BigDecimal gross = BigDecimal.ZERO;
        private BigDecimal allocated = BigDecimal.ZERO;
        private LocalDate required;

        private void require(LocalDate date) {
            required = required == null || date.isBefore(required) ? date : required;
        }
    }

    /** 毛需求按时段归集；不分时段时只有一段 */
    private static TreeMap<LocalDate, Segment> segments(Input in, List<Timed> demands) {
        TreeMap<LocalDate, Segment> segments = new TreeMap<>();
        for (Timed d : demands) {
            Segment s = segments.computeIfAbsent(bucketOf(in, d.date()), k -> new Segment());
            s.gross = s.gross.add(d.qty());
            s.require(d.date());
        }
        return segments;
    }

    /** 日期所在的时段，早于今天的归入当前时段；不分时段时为同一个值 */
    private static LocalDate bucketOf(Input in, LocalDate date) {
        return in.bucket() == MrpBucket.NONE ? LocalDate.MIN : in.bucket().start(date.isBefore(in.today()) ? in.today() : date);
    }

    /** 虚拟件不入库：不扣库存、不建议生产 */
    private static List<MesMrpResult> phantomRows(Input in, Long id, List<Timed> demands) {
        return segments(in, demands).values().stream().map(s -> {
            MesMrpResult r = new MesMrpResult();
            r.setGrossQty(s.gross);
            r.setOnHandQty(BigDecimal.ZERO);
            r.setScheduledQty(BigDecimal.ZERO);
            r.setLateQty(BigDecimal.ZERO);
            r.setAllocatedQty(BigDecimal.ZERO);
            r.setSafetyQty(BigDecimal.ZERO);
            r.setNetQty(s.gross);
            r.setSuggestQty(BigDecimal.ZERO);
            r.setRequiredDate(s.required);
            r.setReleaseDate(s.required);
            r.setStatus(MrpResultStatus.NONE);
            return r;
        }).toList();
    }

    /** 按时段滚动计算一个物料的净需求和建议 */
    private static List<MesMrpResult> netRows(Input in, Long id, List<Timed> demands, PriceResolver pricing) {
        WmsMaterial material = in.materials().get(id);
        MesMaterialPlan attr = in.planAttrs().get(id);
        SupplyType type = in.types().get(id);
        ScmSupplierPrice price = type.purchased() ? in.suppliers().get(id) : null;
        int leadDays = leadDays(type, attr, in.boms().get(id), price);
        BigDecimal safety = Decimals.nz(material.getSafetyStock());
        boolean merged = in.bucket() == MrpBucket.NONE;

        TreeMap<LocalDate, Segment> segments = segments(in, demands);
        // 已分配：日期未定的从一开始就扣减，其余在用料的时段扣减
        BigDecimal allocated = BigDecimal.ZERO;
        for (Timed a : in.allocated().getOrDefault(id, List.of())) {
            if (merged || a.date() == null) {
                allocated = allocated.add(a.qty());
            } else if (a.qty().signum() > 0) {
                Segment s = segments.computeIfAbsent(bucketOf(in, a.date()), k -> new Segment());
                s.allocated = s.allocated.add(a.qty());
                s.require(a.date().isBefore(in.today()) ? in.today() : a.date());
            }
        }
        // 在途：日期未定的从一开始就可用，其余按到货日期排队
        BigDecimal arrived = BigDecimal.ZERO;
        List<Timed> dated = new ArrayList<>();
        for (Timed t : in.scheduled().getOrDefault(id, List.of())) {
            if (merged || t.date() == null) {
                arrived = arrived.add(t.qty());
            } else if (t.qty().signum() > 0) {
                dated.add(t);
            }
        }
        dated.sort(Comparator.comparing(Timed::date));
        Deque<Timed> coming = new ArrayDeque<>(dated);

        List<MesMrpResult> rows = new ArrayList<>();
        BigDecimal balance = in.onHand().getOrDefault(id, BigDecimal.ZERO);
        for (Map.Entry<LocalDate, Segment> e : segments.entrySet()) {
            Segment s = e.getValue();
            while (!coming.isEmpty() && !bucketOf(in, coming.peek().date()).isAfter(e.getKey())) {
                arrived = arrived.add(coming.poll().qty());
            }
            allocated = allocated.add(s.allocated);
            BigDecimal shortage = netQty(s.gross, balance, arrived, allocated, safety);
            if (s.gross.signum() == 0 && shortage.signum() == 0) {
                // 只有工单用料且够用：不列出，已分配和到货并入下一行
                continue;
            }
            MesMrpResult r = new MesMrpResult();
            BigDecimal late = pullLate(coming, shortage, r);
            r.setGrossQty(s.gross);
            r.setOnHandQty(balance);
            r.setScheduledQty(arrived);
            r.setLateQty(late);
            r.setAllocatedQty(allocated);
            r.setSafetyQty(safety);
            r.setNetQty(shortage.subtract(late));
            r.setSuggestQty(MesMaterialService.lotSize(r.getNetQty(), attr, material.isSerialManaged(), price == null ? null : price.getMinQty()));
            r.setRequiredDate(s.required);
            r.setReleaseDate(s.required.minusDays(leadDays));
            if (price != null) {
                r.setSupplierId(price.getSupplierId());
                // 阶梯价：按建议数量
                r.setPrice(pricing.price(price, r.getSuggestQty()));
            }
            r.setStatus(r.getSuggestQty().signum() > 0 ? MrpResultStatus.NEW : MrpResultStatus.NONE);
            rows.add(r);
            balance = balance.add(arrived).add(late).add(r.getSuggestQty()).subtract(allocated).subtract(s.gross);
            arrived = BigDecimal.ZERO;
            allocated = BigDecimal.ZERO;
        }
        return rows;
    }

    /** 用之后才到货的在途抵扣短缺（先到先用），在结果上记录单号和其中最晚的到货日期 */
    private static BigDecimal pullLate(Deque<Timed> coming, BigDecimal shortage, MesMrpResult r) {
        BigDecimal late = BigDecimal.ZERO;
        Set<String> docs = new LinkedHashSet<>();
        while (late.compareTo(shortage) < 0 && !coming.isEmpty()) {
            Timed t = coming.poll();
            BigDecimal used = t.qty().min(shortage.subtract(late));
            late = late.add(used);
            docs.add(t.docNo());
            r.setLateDate(t.date());
            if (used.compareTo(t.qty()) < 0) {
                coming.push(new Timed(t.date(), t.qty().subtract(used), t.docNo()));
            }
        }
        if (!docs.isEmpty()) {
            r.setLateDocs(docs.stream().limit(MAX_LATE_DOCS).collect(Collectors.joining(",")));
        }
        return late;
    }

    /** 净需求 = 毛需求 - (在库 + 在途 - 已分配 - 安全库存)，不小于 0 */
    public static BigDecimal netQty(BigDecimal gross, BigDecimal onHand, BigDecimal scheduled, BigDecimal allocated, BigDecimal safety) {
        BigDecimal available = onHand.add(scheduled).subtract(allocated).subtract(safety);
        return gross.subtract(available).max(BigDecimal.ZERO);
    }

    /** 提前期：物料设置的优先，否则采购 / 委外件取供货价格的（没有为 0），自制件取 BOM 的生产提前期 */
    public static int leadDays(SupplyType type, MesMaterialPlan attr, MesBom bom, ScmSupplierPrice price) {
        return attr != null && attr.getLeadDays() != null ? attr.getLeadDays()
                : type.purchased() ? (price == null ? 0 : price.getLeadDays()) : bom.getLeadDays();
    }

    private static void assignLevel(Long materialId, int level, Map<Long, Integer> levels, Map<Long, List<MesBomItem>> children) {
        if (level > MAX_LEVEL) {
            throw new BizException("mes.error.bomExceedsLevelsMayCircularReference", MAX_LEVEL);
        }
        Integer current = levels.get(materialId);
        if (current != null && current >= level) {
            return;
        }
        levels.put(materialId, level);
        for (MesBomItem item : children.getOrDefault(materialId, List.of())) {
            assignLevel(item.getMaterialId(), level + 1, levels, children);
        }
    }

    private static void explode(List<MesBomItem> items, BigDecimal parentQty, LocalDate date, Map<Long, List<Timed>> gross) {
        for (MesBomItem item : items) {
            BigDecimal qty = parentQty.multiply(WoBomExpander.unitQty(item)).setScale(4, RoundingMode.HALF_UP);
            addDemand(gross, item.getMaterialId(), qty, date);
        }
    }

    private static void addDemand(Map<Long, List<Timed>> gross, Long materialId, BigDecimal qty, LocalDate date) {
        gross.computeIfAbsent(materialId, k -> new ArrayList<>()).add(new Timed(date, qty, null));
    }
}
