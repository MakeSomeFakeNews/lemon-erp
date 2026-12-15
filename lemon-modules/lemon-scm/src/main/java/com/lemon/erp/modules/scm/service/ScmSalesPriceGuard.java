package com.lemon.erp.modules.scm.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.log.OperLogRecorder;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.PermissionService;
import com.lemon.erp.modules.scm.dto.PricingViews.DefaultPrice;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.entity.ScmPriceControl;
import com.lemon.erp.modules.scm.model.BelowCostControl;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.PriceControlMode;
import com.lemon.erp.modules.wms.entity.WmsMaterial;
import com.lemon.erp.modules.wms.service.StockCostService;
import com.lemon.erp.modules.wms.service.WmsMaterialService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.lemon.erp.modules.scm.model.ScmConstants.amount;

/**
 * 销售价格管控（issue #160），作用于手工录入的销售订单和直接开单的销售出库（含其草稿）：
 * <ul>
 *     <li>修改单价（{@value #PERM_PRICE}）：没有权限时单价（折前）必须等于开单默认价（{@link ScmPricingService#defaults}），
 *     取不到默认价的物料不限制；修改原单时保留原来的单价也可以；</li>
 *     <li>修改折扣（{@value #PERM_DISCOUNT}）：没有权限时不能填写行折扣（折扣率、折扣额）和整单优惠；</li>
 *     <li>低于最低售价（价格控制，按行折扣后、促销和整单优惠前的含税单价）：控制方式提示 / 禁止保存 / 需审批，
 *     有 {@value #PERM_BELOW_MIN} 权限的人员豁免；</li>
 *     <li>低于成本价（业务参数 scm.sales.belowCost，按成交价的不含税单价与当前移动加权平均成本比较）：
 *     不控制 / 提示 / 禁止保存 / 需审批，有 {@value #PERM_BELOW_COST} 权限的人员豁免。</li>
 * </ul>
 * 「需审批」：销售订单可以保存，审核时发布了销售订单审批流程则提交审批（流程变量 belowMinPrice / belowCost = 1，可在设计器中设置条件分支），
 * 未发布时只能由有豁免权限的人员审核；直接开单的销售出库没有审批流程，只能由有豁免权限的人员保存记账（开启「进销存单据先存草稿」时
 * 可先存草稿，由有权限的人员审核）。提示、豁免、转审批都记录操作日志（标题「价格管控」），禁止保存的由接口的操作日志记录失败原因
 */
@Service
@RequiredArgsConstructor
public class ScmSalesPriceGuard {

    public static final String PERM_PRICE = "scm:sales:price";
    public static final String PERM_DISCOUNT = "scm:sales:discount";
    public static final String PERM_BELOW_MIN = "scm:sales:belowMinPrice";
    public static final String PERM_BELOW_COST = "scm:sales:belowCost";
    /** 查看成本：提示中显示成本价 */
    private static final String PERM_COST = "wms:stock:cost";

    private static final String LOG_TITLE = "价格管控"; // i18n-ignore 操作日志标题（存库内容）
    /** 单价比较的容差（折算辅助单位、外币时的舍入） */
    private static final BigDecimal TOLERANCE = new BigDecimal("0.001");

    private final PermissionService permissionService;
    private final ScmPricingService pricingService;
    private final ScmPriceControlService priceControl;
    private final StockCostService costService;
    private final WmsMaterialService materialService;
    private final BizRules bizRules;
    private final OperLogRecorder operLog;

    /** 录入的一行：数量、单价按基本单位，单价为折前单价（单据币种） */
    public record Line(Long materialId, BigDecimal qty, BigDecimal price, BigDecimal discountRate, BigDecimal discountAmount) {
    }

    public enum Kind {
        /** 低于最低售价 */
        MIN_PRICE,
        /** 低于成本价 */
        COST
    }

    /**
     * 一项超限
     *
     * @param price 比较的单价（本位币、基本单位）：最低售价为含税单价，成本为不含税单价
     * @param limit 最低售价 / 成本价
     */
    public record Violation(Kind kind, Long materialId, String material, BigDecimal price, BigDecimal limit, PriceControlMode mode) {
    }

    /** 审核时需要审批的原因 */
    public record Approval(boolean belowMinPrice, boolean belowCost) {
        public boolean required() {
            return belowMinPrice || belowCost;
        }
    }

    public boolean canEditPrice() {
        return permissionService.hasPerm(PERM_PRICE);
    }

    public boolean canEditDiscount() {
        return permissionService.hasPerm(PERM_DISCOUNT);
    }

    /**
     * 校验单价、折扣权限
     *
     * @param exchangeRate 单据汇率（本位币为 1）
     * @param keep         修改原单时可以保留的单价：物料 → 原单各行的折前单价（单据币种），新建时为空
     */
    public void checkEditPerms(Long customerId, LocalDate date, BigDecimal exchangeRate, List<Line> lines, BigDecimal wholeDiscount,
                               Map<Long, Set<BigDecimal>> keep) {
        if (!canEditDiscount()) {
            boolean discounted = (wholeDiscount != null && wholeDiscount.signum() > 0)
                    || lines.stream().anyMatch(l -> LineDiscounts.present(l.discountRate(), l.discountAmount()));
            if (discounted) {
                throw new BizException("scm.error.noPermissionDiscount");
            }
        }
        if (canEditPrice() || lines.isEmpty()) {
            return;
        }
        BigDecimal rate = rateOf(exchangeRate);
        List<DefaultPrice> defaults = pricingService.defaults(OrderKind.SALES, customerId, lines.stream().map(Line::materialId).toList(),
                lines.stream().map(Line::qty).toList(), date);
        Map<Long, WmsMaterial> materials = materialService.mapByIds(lines.stream().map(Line::materialId).distinct().toList());
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            BigDecimal d = defaults.get(i).price();
            if (d == null || l.price() == null) {
                continue;
            }
            if (l.price().multiply(rate).subtract(d).abs().compareTo(TOLERANCE.multiply(rate.max(BigDecimal.ONE))) <= 0) {
                continue;
            }
            Set<BigDecimal> kept = keep == null ? Set.of() : keep.getOrDefault(l.materialId(), Set.of());
            if (kept.stream().anyMatch(p -> p.subtract(l.price()).abs().compareTo(TOLERANCE) <= 0)) {
                continue;
            }
            throw new BizException("scm.error.noPermissionChangePrice", label(materials.get(l.materialId()), l.materialId()), plain(d));
        }
    }

    /**
     * 保存时的最低售价、成本价控制：豁免的记录日志，禁止保存的抛异常，需审批的在 allowApprove 为 false（直接开单记账）时也抛异常，
     * 提示和（订单、草稿的）需审批记录日志
     *
     * @param doc          单据描述（如「销售订单 SO2026...」），写入日志
     * @param items        保存的明细（已计算促销、整单优惠）
     * @param exchangeRate 单据汇率
     * @param allowApprove 需审批的可以保存（订单、草稿）
     */
    public void onSave(String doc, List<ScmOrderItem> items, BigDecimal exchangeRate, boolean allowApprove) {
        List<Violation> list = violations(items, exchangeRate);
        if (list.isEmpty()) {
            return;
        }
        List<Violation> rest = exempt(doc, list);
        List<String> errors = new ArrayList<>();
        List<Violation> logged = new ArrayList<>();
        for (Violation v : rest) {
            if (v.mode() == PriceControlMode.BLOCK || v.mode() == PriceControlMode.APPROVE && !allowApprove) {
                errors.add(describe(Messages.locale(), v));
            } else {
                logged.add(v);
            }
        }
        if (!errors.isEmpty()) {
            String key = rest.stream().anyMatch(v -> v.mode() == PriceControlMode.APPROVE && !allowApprove)
                    ? "scm.error.priceNeedsSupervisor" : "scm.error.priceBlocked";
            throw new BizException(key, String.join(Messages.get("scm.label.message"), errors));
        }
        if (!logged.isEmpty()) {
            log(doc, logged.stream().map(v -> Messages.get(Messages.DEFAULT_LOCALE,
                    v.mode() == PriceControlMode.APPROVE ? "scm.text.priceLogApprove" : "scm.text.priceLogWarn",
                    describe(Messages.DEFAULT_LOCALE, v))).toList());
        }
    }

    /**
     * 审核时重新判断（成本价可能已变化）：豁免的记录日志，禁止的抛异常，返回需要审批的原因（调用方据此提交审批或拒绝直接审核）
     */
    public Approval onApprove(String doc, List<ScmOrderItem> items, BigDecimal exchangeRate) {
        List<Violation> list = violations(items, exchangeRate);
        if (list.isEmpty()) {
            return new Approval(false, false);
        }
        List<Violation> rest = exempt(doc, list);
        List<String> errors = rest.stream().filter(v -> v.mode() == PriceControlMode.BLOCK).map(v -> describe(Messages.locale(), v)).toList();
        if (!errors.isEmpty()) {
            throw new BizException("scm.error.priceBlocked", String.join(Messages.get("scm.label.message"), errors));
        }
        return new Approval(rest.stream().anyMatch(v -> v.kind() == Kind.MIN_PRICE && v.mode() == PriceControlMode.APPROVE),
                rest.stream().anyMatch(v -> v.kind() == Kind.COST && v.mode() == PriceControlMode.APPROVE));
    }

    /** 需要审批但没有发布审批流程、审核人也没有豁免权限 */
    public void rejectDirectApprove(Approval a) {
        throw new BizException("scm.error.priceApprovalRequired", Messages.get(a.belowMinPrice() && a.belowCost() ? "scm.label.belowMinAndCost"
                : a.belowMinPrice() ? "scm.label.belowMinPrice" : "scm.label.belowCost"));
    }

    /** 已提交审批时记录日志 */
    public void logSubmitted(String doc, Approval a) {
        log(doc, List.of(Messages.get(Messages.DEFAULT_LOCALE, "scm.text.priceLogSubmitted",
                Messages.get(Messages.DEFAULT_LOCALE, a.belowMinPrice() && a.belowCost() ? "scm.label.belowMinAndCost"
                        : a.belowMinPrice() ? "scm.label.belowMinPrice" : "scm.label.belowCost"))));
    }

    /**
     * 各行的超限（不判断权限），赠品不判断
     *
     * @param exchangeRate 单据汇率
     */
    public List<Violation> violations(List<ScmOrderItem> items, BigDecimal exchangeRate) {
        List<ScmOrderItem> lines = items.stream().filter(i -> !Integer.valueOf(1).equals(i.getGift()) && i.getQty() != null
                && i.getQty().signum() > 0).toList();
        if (lines.isEmpty()) {
            return List.of();
        }
        BigDecimal rate = rateOf(exchangeRate);
        List<Long> ids = lines.stream().map(ScmOrderItem::getMaterialId).distinct().toList();
        Map<Long, ScmPriceControl> controls = priceControl.ofMaterials(ids).stream().filter(c -> c.getMinSalePrice() != null)
                .collect(Collectors.toMap(ScmPriceControl::getMaterialId, Function.identity(), (a, b) -> a));
        BelowCostControl costMode = bizRules.option(ScmBizRules.SALES_BELOW_COST, BelowCostControl.class);
        Map<Long, BigDecimal> costs = costMode == BelowCostControl.NONE ? Map.of() : costService.unitCosts(ids);
        if (controls.isEmpty() && costs.isEmpty()) {
            return List.of();
        }
        Map<Long, WmsMaterial> materials = materialService.mapByIds(ids);
        List<Violation> result = new ArrayList<>();
        for (ScmOrderItem item : lines) {
            String name = label(materials.get(item.getMaterialId()), item.getMaterialId());
            ScmPriceControl c = controls.get(item.getMaterialId());
            if (c != null) {
                BigDecimal price = minPriceBasis(item).multiply(rate).setScale(4, RoundingMode.HALF_UP);
                if (price.compareTo(c.getMinSalePrice()) < 0) {
                    result.add(new Violation(Kind.MIN_PRICE, item.getMaterialId(), name, price, c.getMinSalePrice(),
                            c.getControlMode() == null ? PriceControlMode.WARN : c.getControlMode()));
                }
            }
            BigDecimal cost = costs.get(item.getMaterialId());
            if (cost != null && cost.signum() > 0 && item.getAmount() != null) {
                BigDecimal net = item.getAmount().multiply(rate).multiply(Decimals.HUNDRED)
                        .divide(item.getQty().multiply(Decimals.HUNDRED.add(Decimals.nz(item.getTaxRate()))), 4, RoundingMode.HALF_UP);
                if (net.compareTo(cost.setScale(4, RoundingMode.HALF_UP)) < 0) {
                    result.add(new Violation(Kind.COST, item.getMaterialId(), name, net, cost.setScale(4, RoundingMode.HALF_UP),
                            PriceControlMode.valueOf(costMode.name())));
                }
            }
        }
        return result;
    }

    /** 页面提示：各行的超限（不抛异常、不记日志），带当前用户是否豁免 */
    public List<com.lemon.erp.modules.scm.dto.PricingViews.PriceCheckRow> check(List<com.lemon.erp.modules.scm.dto.PricingViews.PriceCheckLine> lines) {
        List<ScmOrderItem> items = new ArrayList<>();
        for (com.lemon.erp.modules.scm.dto.PricingViews.PriceCheckLine l : lines) {
            ScmOrderItem item = new ScmOrderItem();
            item.setMaterialId(l.materialId());
            item.setQty(l.qty() == null || l.qty().signum() <= 0 ? BigDecimal.ONE : l.qty());
            item.setPrice(l.price() == null ? BigDecimal.ZERO : l.price());
            item.setNetPrice(item.getPrice());
            item.setTaxRate(l.taxRate());
            item.setAmount(amount(item.getQty(), item.getPrice()));
            items.add(item);
        }
        boolean min = permissionService.hasPerm(PERM_BELOW_MIN);
        boolean cost = permissionService.hasPerm(PERM_BELOW_COST);
        List<com.lemon.erp.modules.scm.dto.PricingViews.PriceCheckRow> rows = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).getMaterialId() == null) {
                continue;
            }
            for (Violation v : violations(List.of(items.get(i)), BigDecimal.ONE)) {
                rows.add(new com.lemon.erp.modules.scm.dto.PricingViews.PriceCheckRow(i, v.kind().name(), v.mode().name(),
                        v.kind() == Kind.MIN_PRICE ? min : cost, describe(Messages.locale(), v)));
            }
        }
        return rows;
    }

    /**
     * 最低售价比较的单价（单据币种、含税、基本单位）：行折扣后、促销和整单优惠前。保存时为计算出的折后单价，
     * 已保存的明细按 原价 − 行折扣额 / 数量 推算，没有行折扣时为原价（促销前），没有原价时为单价
     */
    static BigDecimal minPriceBasis(ScmOrderItem item) {
        if (item.getNetPrice() != null) {
            return item.getNetPrice();
        }
        BigDecimal discount = Decimals.nz(item.getDiscountAmount());
        if (item.getOrigPrice() != null && discount.signum() > 0 && item.getQty().signum() > 0) {
            return amount(item.getQty(), item.getOrigPrice()).subtract(discount).divide(item.getQty(), 4, RoundingMode.HALF_UP);
        }
        return item.getOrigPrice() != null ? item.getOrigPrice() : item.getPrice();
    }

    /** 去掉当前用户有豁免权限的项（记录日志），返回其余的 */
    private List<Violation> exempt(String doc, List<Violation> list) {
        boolean min = permissionService.hasPerm(PERM_BELOW_MIN);
        boolean cost = permissionService.hasPerm(PERM_BELOW_COST);
        List<Violation> exempted = list.stream().filter(v -> v.kind() == Kind.MIN_PRICE ? min : cost).toList();
        if (!exempted.isEmpty()) {
            log(doc, exempted.stream().map(v -> Messages.get(Messages.DEFAULT_LOCALE, "scm.text.priceLogExempt",
                    describe(Messages.DEFAULT_LOCALE, v))).toList());
        }
        return list.stream().filter(v -> !(v.kind() == Kind.MIN_PRICE ? min : cost)).toList();
    }

    /** 一项超限的说明：成本价只对有「查看成本」权限的人员显示金额 */
    private String describe(Locale locale, Violation v) {
        if (v.kind() == Kind.MIN_PRICE) {
            return Messages.get(locale, "scm.text.unitPriceBelowMinimumSalesPrice", v.material(), plain(v.price()), plain(v.limit()));
        }
        return permissionService.hasPerm(PERM_COST)
                ? Messages.get(locale, "scm.text.priceBelowCostWithCost", v.material(), plain(v.price()), plain(v.limit()))
                : Messages.get(locale, "scm.text.priceBelowCost", v.material());
    }

    private void log(String doc, Collection<String> lines) {
        operLog.record(LOG_TITLE, OperType.OTHER, "ScmSalesPriceGuard", doc + "：" + String.join("；", lines)); // i18n-ignore 存库内容
    }

    private static BigDecimal rateOf(BigDecimal exchangeRate) {
        return exchangeRate == null || exchangeRate.signum() <= 0 ? BigDecimal.ONE : exchangeRate;
    }

    private static String label(WmsMaterial m, Long id) {
        return m == null ? String.valueOf(id) : m.getCode() + " " + m.getName();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
