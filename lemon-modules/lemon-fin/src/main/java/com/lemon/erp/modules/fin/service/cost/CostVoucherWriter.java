package com.lemon.erp.modules.fin.service.cost;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.entity.FinMaterialCost;
import com.lemon.erp.modules.fin.entity.FinWoCost;
import com.lemon.erp.modules.fin.event.ProjectIssueValuation.Item;
import com.lemon.erp.modules.fin.mapper.FinVoucherEntryMapper;
import com.lemon.erp.modules.fin.model.AccountRole;
import com.lemon.erp.modules.fin.model.VoucherLine;
import com.lemon.erp.modules.fin.model.VoucherSource;
import com.lemon.erp.modules.fin.service.FinAccountRuleService;
import com.lemon.erp.modules.fin.service.FinVoucherService;
import com.lemon.erp.modules.fin.service.cost.CostCalculator.AmountSplit;
import com.lemon.erp.modules.fin.service.cost.CostCalculator.CostResult;
import com.lemon.erp.modules.fin.service.cost.CostCalculator.OtherOutShares;
import com.lemon.erp.modules.fin.service.cost.CostRows.Assembly;
import com.lemon.erp.modules.fin.service.cost.CostRows.ConsumeRow;
import com.lemon.erp.modules.fin.service.cost.CostRows.CostMaterial;
import com.lemon.erp.modules.fin.service.cost.CostRows.QtyAmount;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static com.lemon.erp.modules.fin.service.cost.Valuation.money;

/**
 * 成本结转凭证（未审核）：领料 借 生产成本 / 贷 原材料、库存商品；人工、制造费用 借 生产成本 / 贷 制造费用
 * （生产岗位工资计提时计入制造费用）；制造费用差异（期末制造费用余额）转主营业务成本；关闭工单的剩余在产品转主营业务成本；
 * 完工 借 库存商品 / 贷 生产成本；销售成本 借 主营业务成本 / 贷 存货；项目领料 借 合同履约成本（按项目辅助核算）；委外发料 借 委托加工物资；
 * 工序委外的加工费在应付单的凭证中已 借 生产成本 / 贷 应付账款，这里不再生成分录，完工时一并从生产成本转出；
 * 其他出入库 待处理财产损溢（填写了收发类别的按类别取凭证科目设置中的对方科目）
 */
@Component
@RequiredArgsConstructor
public class CostVoucherWriter {

    private final FinVoucherEntryMapper entryMapper;
    private final FinAccountRuleService accountRules;
    private final FinVoucherService voucherService;

    /**
     * 生成的凭证
     *
     * @param voucherId        凭证 ID，没有非零分录时为空
     * @param overheadVariance 制造费用差异（实际发生 - 按费率分配），转入主营业务成本
     */
    public record CostVoucher(Long voucherId, BigDecimal overheadVariance, Map<Item, BigDecimal> projectIssues) {
    }

    /** 生成成本结转凭证（业务日期为期末），所有分录都为 0 时不生成 */
    public CostVoucher write(CostSource src, CostResult result, LocalDate end) {
        Lines lines = lines(src, result);
        Long voucherId = lines.lines().isEmpty() ? null
                : voucherService.createGenerated(end, VoucherSource.COST, String.valueOf(src.getPeriod()), lines.lines());
        return new CostVoucher(voucherId, lines.overheadVariance(), lines.projectIssues());
    }

    /** 凭证分录（全部为 0 时为空）与制造费用差异 */
    record Lines(List<VoucherLine> lines, BigDecimal overheadVariance, Map<Item, BigDecimal> projectIssues) {
    }

    Lines lines(CostSource src, CostResult result) {
        int period = src.getPeriod();
        Map<Long, FinMaterialCost> materials = result.materials();
        Map<Long, FinWoCost> woCosts = result.woCosts();
        Function<Long, String> category = materialId -> {
            CostMaterial m = src.getMaterials().get(materialId);
            return m == null ? null : m.category();
        };
        String summary = "结转 " + period + " 期间成本"; // i18n-ignore
        Long wip = accountRules.accountId(AccountRole.PRODUCTION_COST);
        // 物料分类 → 存货科目
        Map<String, Long> inventoryAccounts = new HashMap<>();
        Function<String, Long> inventory = cat -> inventoryAccounts.computeIfAbsent(cat,
                k -> accountRules.accountId(AccountRole.INVENTORY, k));
        List<VoucherLine> lines = new ArrayList<>();
        // 领料：按领用物料的存货科目，金额取工单成本中的材料成本合计（与工单口径一致）
        Map<Long, BigDecimal> issueByAccount = new HashMap<>();
        materials.values().forEach(c -> issueByAccount.merge(inventory.apply(category.apply(c.getMaterialId())), c.getIssueAmount(), BigDecimal::add));
        BigDecimal issueTotal = Decimals.sum(issueByAccount.values());
        BigDecimal woMaterial = Decimals.sum(woCosts.values(), FinWoCost::getMaterialCost);
        lines.add(VoucherLine.debit(summary + "-生产领料", wip, null, woMaterial)); // i18n-ignore
        issueByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-生产领料", code, null, amount))); // i18n-ignore
        // 工单材料成本与物料领用金额的尾差（四舍五入）计入生产成本
        BigDecimal diff = issueTotal.subtract(woMaterial);
        if (diff.signum() != 0) {
            lines.add(VoucherLine.debit(summary + "-生产领料", wip, null, diff)); // i18n-ignore
        }
        // 人工、制造费用按工时 × 费率分配到工单：生产岗位工资计提时已计入制造费用，这里从制造费用转出
        Long overheadAccount = accountRules.accountId(AccountRole.MANUFACTURING_OVERHEAD);
        BigDecimal labor = Decimals.sum(woCosts.values(), FinWoCost::getLaborCost);
        lines.add(VoucherLine.debit(summary + "-直接人工", wip, null, labor)); // i18n-ignore
        lines.add(VoucherLine.credit(summary + "-直接人工", overheadAccount, null, labor)); // i18n-ignore
        BigDecimal overhead = Decimals.sum(woCosts.values(), FinWoCost::getOverheadCost);
        lines.add(VoucherLine.debit(summary + "-制造费用", wip, null, overhead)); // i18n-ignore
        lines.add(VoucherLine.credit(summary + "-制造费用", overheadAccount, null, overhead)); // i18n-ignore
        // 制造费用差异：截至期末的制造费用余额（实际发生 - 已分配）全部转入主营业务成本
        BigDecimal balance = entryMapper.sumBalanceUpTo(overheadAccount, period);
        BigDecimal overheadVariance = money(Decimals.nz(balance).subtract(labor).subtract(overhead));
        lines.add(VoucherLine.debit(summary + "-制造费用差异", accountRules.accountId(AccountRole.COST_OF_SALES), null, overheadVariance)); // i18n-ignore
        lines.add(VoucherLine.credit(summary + "-制造费用差异", overheadAccount, null, overheadVariance)); // i18n-ignore
        // 关闭工单的剩余在产品转生产损失（计入主营业务成本）
        BigDecimal loss = Decimals.sum(woCosts.values(), FinWoCost::getLossAmount);
        lines.add(VoucherLine.debit(summary + "-关闭工单损失", accountRules.accountId(AccountRole.COST_OF_SALES), null, loss)); // i18n-ignore
        lines.add(VoucherLine.credit(summary + "-关闭工单损失", wip, null, loss)); // i18n-ignore
        // 完工入库：按产品的存货科目
        Map<Long, BigDecimal> finishedByAccount = new HashMap<>();
        for (FinWoCost w : woCosts.values()) {
            Long product = src.getWorkOrders().get(w.getWoId()).materialId();
            finishedByAccount.merge(inventory.apply(category.apply(product)), w.getFinishedAmount(), BigDecimal::add);
        }
        finishedByAccount.forEach((code, amount) -> lines.add(VoucherLine.debit(summary + "-完工入库", code, null, amount))); // i18n-ignore
        BigDecimal finished = Decimals.sum(finishedByAccount.values());
        lines.add(VoucherLine.credit(summary + "-完工入库", wip, null, finished)); // i18n-ignore
        // 销售成本、其他出入库
        Map<Long, BigDecimal> salesByAccount = new HashMap<>();
        // 主营业务成本按物料分类取科目
        Map<String, BigDecimal> salesByCategory = new HashMap<>();
        Map<Long, BigDecimal> otherByAccount = new HashMap<>();
        Map<Long, BigDecimal> projectByAccount = new HashMap<>();
        Map<Long, BigDecimal> outsourceByAccount = new HashMap<>();
        Map<Long, BigDecimal> serviceByAccount = new HashMap<>();
        Map<Long, BigDecimal> assemblyOutByAccount = new HashMap<>();
        // 项目 → 项目领料金额（借 合同履约成本，按项目辅助核算，与项目月结贷方口径一致；键为空表示对应不到项目）
        Map<Long, BigDecimal> projectDebits = new LinkedHashMap<>();
        Map<Item, BigDecimal> projectIssues = new LinkedHashMap<>();
        OtherOutSplit split = new OtherOutSplit(src, result);
        materials.values().forEach(c -> {
            Long code = inventory.apply(category.apply(c.getMaterialId()));
            salesByAccount.merge(code, c.getSalesAmount(), BigDecimal::add);
            salesByCategory.merge(category.apply(c.getMaterialId()), c.getSalesAmount(), BigDecimal::add);
            // 按物料账的其他出库金额累计分摊。有净退回的物料仍取逐笔金额。
            ActualOut out = result.actualOuts().get(c.getMaterialId());
            BigDecimal project = split.amount(c, ActualOut.Kind.PROJECT, src.getProjectOut());
            BigDecimal outsource = split.amount(c, ActualOut.Kind.OUTSOURCE, src.getOutsourceOut());
            BigDecimal service = split.amount(c, ActualOut.Kind.SERVICE, src.getServiceOut());
            BigDecimal assemblyOutAmount = split.amount(c, ActualOut.Kind.ASSEMBLY, src.getAssemblyOut());
            assemblyOutByAccount.merge(code, assemblyOutAmount, BigDecimal::add);
            projectByAccount.merge(code, project, BigDecimal::add);
            (out != null ? out.projectAmounts() : splitByProject(src.getProjectOutByProject().getOrDefault(c.getMaterialId(), Map.of()),
                    src.getProjectOut().getOrDefault(c.getMaterialId(), BigDecimal.ZERO), c.getUnitCost(), project))
                    .forEach((p, amount) -> {
                        projectDebits.merge(p, amount, BigDecimal::add);
                        if (p != null) {
                            projectIssues.put(new Item(p, c.getMaterialId()), amount);
                        }
                    });
            outsourceByAccount.merge(code, outsource, BigDecimal::add);
            serviceByAccount.merge(code, service, BigDecimal::add);
            otherByAccount.merge(code, c.getOtherInAmount().subtract(c.getOtherOutAmount()).add(project).add(outsource).add(service)
                    .add(assemblyOutAmount), BigDecimal::add);
        });
        Long contractCost = accountRules.accountId(AccountRole.CONTRACT_COST);
        projectDebits.forEach((p, amount) -> lines.add(
                VoucherLine.debit(summary + "-项目领料", contractCost, null, amount).withProject(p))); // i18n-ignore
        projectByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-项目领料", code, null, amount))); // i18n-ignore
        // 委外收货核销用料：借 委外件存货科目 / 贷 委托加工物资
        Map<Long, BigDecimal> consumedByAccount = new HashMap<>();
        result.outsourceConsumedAmount().forEach((product, amount) -> consumedByAccount.merge(inventory.apply(category.apply(product)), amount, BigDecimal::add));
        consumedByAccount.forEach((code, amount) -> lines.add(VoucherLine.debit(summary + "-委外核销用料", code, null, amount))); // i18n-ignore
        BigDecimal consumedTotal = Decimals.sum(consumedByAccount.values());
        lines.add(VoucherLine.credit(summary + "-委外核销用料", accountRules.accountId(AccountRole.OUTSOURCE_MATERIAL), null, consumedTotal)); // i18n-ignore
        BigDecimal outsource = Decimals.sum(outsourceByAccount.values());
        lines.add(VoucherLine.debit(summary + "-委外发料", accountRules.accountId(AccountRole.OUTSOURCE_MATERIAL), null, outsource)); // i18n-ignore
        outsourceByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-委外发料", code, null, amount))); // i18n-ignore
        // 低值易耗品部门领用：按实际单价一次摊销，借 领用单的费用科目（领用部门），贷 周转材料；不再计入待处理财产损溢
        Map<Long, BigDecimal> consumeByAccount = new HashMap<>();
        // 分摊到部门时保持固定顺序，避免查询顺序改变尾差归属。
        Comparator<Long> byId = Comparator.nullsLast(Comparator.naturalOrder());
        for (ConsumeRow row : src.getConsumes().stream().sorted(Comparator.comparing(ConsumeRow::materialId)
                .thenComparing(ConsumeRow::deptId, byId).thenComparing(ConsumeRow::accountId, byId)).toList()) {
            FinMaterialCost c = materials.get(row.materialId());
            if (c == null) {
                continue;
            }
            BigDecimal amount = split.take(c, ActualOut.Kind.CONSUME, row.qty());
            lines.add(VoucherLine.debit(summary + "-低值易耗品领用", row.accountId(), row.deptId(), amount)); // i18n-ignore
            consumeByAccount.merge(inventory.apply(category.apply(c.getMaterialId())), amount, BigDecimal::add);
        }
        consumeByAccount.forEach((code, amount) -> {
            lines.add(VoucherLine.credit(summary + "-低值易耗品领用", code, null, amount)); // i18n-ignore
            otherByAccount.merge(code, amount, BigDecimal::add);
        });
        // 组装拆卸：借 入库物料（组装的成套件、拆卸的子件）的存货科目 / 贷 出库物料的存货科目，尾差计入待处理财产损溢
        Map<Long, BigDecimal> assemblyInByAccount = new HashMap<>();
        for (Assembly a : src.getAssemblies()) {
            result.assemblyAmounts().get(a.no())
                    .forEach((m, amount) -> assemblyInByAccount.merge(inventory.apply(category.apply(m)), amount, BigDecimal::add));
        }
        assemblyInByAccount.forEach((code, amount) -> lines.add(VoucherLine.debit(summary + "-组装拆卸", code, null, amount))); // i18n-ignore
        assemblyOutByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-组装拆卸", code, null, amount))); // i18n-ignore
        BigDecimal assemblyDiff = Decimals.sum(assemblyOutByAccount.values())
                .subtract(Decimals.sum(assemblyInByAccount.values()));
        lines.add(VoucherLine.debit(summary + "-组装拆卸尾差", accountRules.accountId(AccountRole.PENDING_LOSS), null, assemblyDiff)); // i18n-ignore
        BigDecimal service = Decimals.sum(serviceByAccount.values());
        lines.add(VoucherLine.debit(summary + "-售后备件", accountRules.accountId(AccountRole.SELLING_EXPENSE), null, service)); // i18n-ignore
        serviceByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-售后备件", code, null, amount))); // i18n-ignore
        salesByCategory.forEach((cat, amount) -> lines.add(
                VoucherLine.debit(summary + "-销售成本", accountRules.accountId(AccountRole.COST_OF_SALES, cat), null, amount))); // i18n-ignore
        salesByAccount.forEach((code, amount) -> lines.add(VoucherLine.credit(summary + "-销售成本", code, null, amount))); // i18n-ignore
        BigDecimal other = Decimals.sum(otherByAccount.values());
        otherByAccount.forEach((code, amount) -> lines.add(VoucherLine.debit(summary + "-其他出入库", code, null, amount))); // i18n-ignore
        otherOffsets(src, result, other, split).forEach((account, amount) -> lines.add(VoucherLine.credit(summary + "-其他出入库", account, null, amount))); // i18n-ignore
        return new Lines(lines.stream().anyMatch(l -> !l.isZero()) ? lines : List.of(), overheadVariance, Map.copyOf(projectIssues));
    }

    /** 同一物料的各去向共用累计数量。差额留在其他出库，不从显示单价反算已分摊的金额。 */
    private static final class OtherOutSplit {
        private final CostResult result;
        private final Map<Long, AmountSplit> allocated = new HashMap<>();

        OtherOutSplit(CostSource src, CostResult result) {
            this.result = result;
            // 部门领用、已分类及未分类的其他出库共用剩余金额。先检查所有份额，
            // 若含红字或已知数量超过净额，整组沿用核算单价，不能把已舍入的净额当作单价依据。
            Map<Long, BigDecimal> remaining = new HashMap<>();
            result.otherOutBases().forEach((m, shares) -> {
                if (shares.rest().qty().signum() > 0) {
                    remaining.put(m, shares.rest().qty());
                }
            });
            // 逐笔计价时领用金额独立于其他收发类别。部门合计数量匹配时分完该笔金额。
            Map<Long, BigDecimal> consumeLeft = new HashMap<>();
            result.actualOuts().forEach((m, out) -> {
                BigDecimal qty = out.qty(ActualOut.Kind.CONSUME);
                if (qty.signum() > 0) {
                    consumeLeft.put(m, qty);
                }
            });
            for (ConsumeRow row : src.getConsumes()) {
                deduct(remaining, row.materialId(), row.qty());
                deduct(consumeLeft, row.materialId(), row.qty());
            }
            consumeLeft.forEach((m, left) -> {
                if (left.signum() == 0) {
                    ActualOut out = result.actualOuts().get(m);
                    allocated.put(m, new AmountSplit(new QtyAmount(out.qty(ActualOut.Kind.CONSUME), out.amount(ActualOut.Kind.CONSUME))));
                }
            });
            src.getCategoryOut().forEach((m, byCategory) -> byCategory.values().forEach(q -> deduct(remaining, m, q)));
            remaining.keySet().forEach(m -> allocated.put(m, new AmountSplit(result.otherOutBases().get(m).rest())));
        }

        private static void deduct(Map<Long, BigDecimal> remaining, Long material, BigDecimal qty) {
            remaining.computeIfPresent(material, (m, left) ->
                    qty.signum() < 0 || qty.compareTo(left) > 0 ? null : left.subtract(qty));
        }

        BigDecimal amount(FinMaterialCost c, ActualOut.Kind kind, Map<Long, BigDecimal> quantities) {
            ActualOut actual = result.actualOuts().get(c.getMaterialId());
            if (actual != null) {
                return actual.amount(kind);
            }
            OtherOutShares shares = result.otherOutBases().get(c.getMaterialId());
            if (shares == null) {
                return money(quantities.getOrDefault(c.getMaterialId(), BigDecimal.ZERO).multiply(c.getUnitCost()));
            }
            return switch (kind) {
                case PROJECT -> shares.project();
                case OUTSOURCE -> shares.outsource();
                case SERVICE -> shares.service();
                case ASSEMBLY -> shares.assembly();
                default -> throw new IllegalArgumentException(kind.name());
            };
        }

        BigDecimal take(FinMaterialCost c, ActualOut.Kind kind, BigDecimal qty) {
            AmountSplit split = allocated.get(c.getMaterialId());
            return split == null ? money(qty.multiply(outUnit(result, c, kind))) : split.take(qty);
        }
    }

    private static BigDecimal outUnit(CostResult result, FinMaterialCost c, ActualOut.Kind kind) {
        ActualOut out = result.actualOuts().get(c.getMaterialId());
        return out == null ? c.getUnitCost() : out.unit(kind, c.getUnitCost());
    }

    private static BigDecimal receiptAmount(CostResult result, FinMaterialCost c, String category, BigDecimal qty) {
        BigDecimal actual = result.categoryReceipts().getOrDefault(c.getMaterialId(), Map.of()).get(category);
        return actual != null ? actual : money(qty.multiply(c.getUnitCost()));
    }

    /**
     * 按项目顺序计算累计数量对应的金额，再用相邻累计金额之差分摊到项目。
     * 正向领料不会分到负数，退料保留负号；无法关联项目的数量按剩余金额入账。
     *
     * @param byProject 项目 → 数量
     * @param totalQty  物料的项目领料总数量
     * @param total     物料的项目领料金额
     * @return 项目（为空表示不带项目）→ 金额
     */
    static Map<Long, BigDecimal> splitByProject(Map<Long, BigDecimal> byProject, BigDecimal totalQty, BigDecimal unitCost,
                                                BigDecimal total) {
        Map<Long, BigDecimal> result = new LinkedHashMap<>();
        BigDecimal qty = BigDecimal.ZERO;
        BigDecimal given = BigDecimal.ZERO;
        // 领退相抵后的净额不能反推正向领料单价，正负混合时沿用本期单价，最后一项补差。
        boolean proportional = totalQty.signum() > 0 && byProject.values().stream().noneMatch(v -> v.signum() < 0)
                && Decimals.sum(byProject.values()).compareTo(totalQty) <= 0;
        for (Map.Entry<Long, BigDecimal> e : byProject.entrySet()) {
            if (e.getValue().signum() == 0) {
                continue;
            }
            qty = qty.add(e.getValue());
            BigDecimal cumulative = qty.compareTo(totalQty) == 0 ? total : proportional
                    ? CostCalculator.shareOf(total, qty, totalQty) : money(qty.multiply(unitCost));
            result.put(e.getKey(), cumulative.subtract(given));
            given = cumulative;
        }
        if (given.compareTo(total) != 0) {
            result.merge(null, total.subtract(given), BigDecimal::add);
        }
        return result;
    }

    /**
     * 其他出入库的对方科目（贷方金额，负数记借方）：填写了收发类别的按分摊金额或本期单价拆出，
     * 出库 借 出库类别的对方科目、入库 贷 入库类别的对方科目（凭证科目设置，未设置时同待处理财产损溢）；
     * 其余（盘盈盘亏、未填类别、计价差额等）计入待处理财产损溢，存货科目的金额不变
     *
     * @param other 其他出入库使存货增加的净额
     */
    private Map<Long, BigDecimal> otherOffsets(CostSource src, CostResult result, BigDecimal other, OtherOutSplit out) {
        Long pendingLoss = accountRules.accountId(AccountRole.PENDING_LOSS);
        Map<Long, BigDecimal> offsets = new LinkedHashMap<>();
        offsets.put(pendingLoss, other);
        Map<String, Long> accounts = new HashMap<>();
        BiConsumer<Map<Long, Map<String, BigDecimal>>, AccountRole> split = (byMaterial, role) -> byMaterial.forEach((m, byCategory) -> {
            FinMaterialCost c = result.materials().get(m);
            if (c == null) {
                return;
            }
            // 按固定的收发类别顺序分配尾差。
            new TreeMap<>(byCategory).forEach((cat, qty) -> {
                // 入库贷方为正，出库记借方（贷方为负）
                ActualOut actual = result.actualOuts().get(m);
                BigDecimal amount = role == AccountRole.OTHER_IN_OFFSET ? receiptAmount(result, c, cat, qty)
                        : actual != null ? actual.categoryAmount(cat) : out.take(c, ActualOut.Kind.OTHER, qty);
                BigDecimal credit = role == AccountRole.OTHER_IN_OFFSET ? amount : amount.negate();
                Long account = accounts.computeIfAbsent(role.name() + ":" + cat, k -> accountRules.accountId(role, cat));
                offsets.merge(account, credit, BigDecimal::add);
                offsets.merge(pendingLoss, credit.negate(), BigDecimal::add);
            });
        });
        split.accept(src.getCategoryIn(), AccountRole.OTHER_IN_OFFSET);
        split.accept(src.getCategoryOut(), AccountRole.OTHER_OUT_OFFSET);
        return offsets;
    }
}
