package com.lemon.erp.modules.bi.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.framework.data.Sort;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.framework.data.Sorts;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.security.datascope.DataPermission;
import com.lemon.erp.modules.bi.dto.JxcQuery;
import com.lemon.erp.modules.bi.dto.JxcViews;
import com.lemon.erp.modules.bi.mapper.BiJxcMapper;
import com.lemon.erp.modules.bi.model.JxcDimension;
import com.lemon.erp.modules.fin.dto.AdjustRow;
import com.lemon.erp.modules.fin.model.AdjustMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.DateTimeException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 进销存报表：销售报表、进货报表（汇总 → 商品明细，或汇总 → 单据列表 → 单据明细）、经营状况。
 * 实时汇总 scm_trade_doc（不依赖数据仓库），按出入库单的制单人部门 + 制单人做数据权限；净额 = 出库（入库）− 退货
 */
@Service
@RequiredArgsConstructor
public class BiJxcService {

    /** 汇总最多返回的行数（按净额从大到小），合计仍为全部 */
    static final int SUMMARY_LIMIT = 1000;
    /** 明细导出最多行数 */
    static final int EXPORT_LIMIT = 5000;
    /** 销售、进货、商品分析的最大日期跨度（天） */
    static final int MAX_DAYS = 366;
    /** 经营状况（按月走势）、RFM 的最大日期跨度（天） */
    static final int MAX_DAYS_LONG = 731;
    /** 客户销售分布单独列出的客户数 */
    private static final int TOP_CUSTOMERS = 10;

    private final BiJxcMapper jxcMapper;

    // ---------------------------------------------------------------- 销售 / 进货

    /** 汇总；sales = true 销售报表，false 进货报表 */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.Summary summary(boolean sales, JxcDimension dim, JxcQuery q) {
        prepare(sales, q, MAX_DAYS);
        if (dim == null || !dim.supports(sales)) {
            throw new BizException("bi.error.jxcInvalidDimension", String.valueOf(dim));
        }
        return doSummary(sales, dim, q);
    }

    /**
     * 明细（分页），带汇总的筛选条件和穿透的维度取值；调整项按 {@link JxcQuery#getAdjustMode()} 汇总到底部（默认）或分摊到各行，
     * summary 为全部明细的合计（与汇总行一致）
     */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DetailPage detail(boolean sales, JxcQuery q, long current, long size) {
        return detail(sales, q, null, current, size);
    }

    /** 带列头排序（issue #122），可排序的列见 {@link #detailSorts}，不传时按业务日期、单据 */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DetailPage detail(boolean sales, JxcQuery q, SortParam sort, long current, long size) {
        prepare(sales, q, MAX_DAYS);
        q.setAdjustMode(AdjustMode.orDefault(q.getAdjustMode()));
        boolean bottom = q.getAdjustMode() == AdjustMode.BOTTOM;
        Sort order = detailSorts(sales, bottom).resolve(sort);
        Page<JxcViews.DetailRow> page = jxcMapper.selectDetail(Page.of(current, size), sales, q, order);
        page.getRecords().forEach(r -> fillDetail(sales, bottom, r));
        JxcViews.SummaryRow total = total(sales, q);
        return new JxcViews.DetailPage(page.getRecords(), page.getTotal(), adjustments(sales, bottom, total), total);
    }

    /** 导出明细：最多 {@link #EXPORT_LIMIT} 行，排序、调整行与合计同 {@link #detail} */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DetailExport export(boolean sales, JxcQuery q, SortParam sort) {
        prepare(sales, q, MAX_DAYS);
        q.setAdjustMode(AdjustMode.orDefault(q.getAdjustMode()));
        boolean bottom = q.getAdjustMode() == AdjustMode.BOTTOM;
        Sort order = detailSorts(sales, bottom).resolve(sort);
        List<JxcViews.DetailRow> list = jxcMapper.selectDetailList(sales, q, order, EXPORT_LIMIT + 1);
        List<JxcViews.DetailRow> rows = new ArrayList<>(list.subList(0, Math.min(list.size(), EXPORT_LIMIT)));
        rows.forEach(r -> fillDetail(sales, bottom, r));
        JxcViews.SummaryRow total = total(sales, q);
        return new JxcViews.DetailExport(rows, list.size() > EXPORT_LIMIT, adjustments(sales, bottom, total), total);
    }

    /**
     * 单据列表（分页）：汇总项下的出入库单 / 退货单，每张一行，金额为该单中符合条件的明细合计（与明细同一取数和口径），
     * summary 为全部单据的合计（与汇总行一致）
     */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DocPage docs(boolean sales, JxcQuery q, long current, long size) {
        return docs(sales, q, null, current, size);
    }

    /** 带列头排序（issue #122），可排序的列见 {@link #docSorts}，不传时按业务日期、单据 */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DocPage docs(boolean sales, JxcQuery q, SortParam sort, long current, long size) {
        prepare(sales, q, MAX_DAYS);
        Sort order = docSorts(sales).resolve(sort);
        Page<JxcViews.DocRow> page = jxcMapper.selectDocs(Page.of(current, size), sales, q, order);
        page.getRecords().forEach(r -> fillDoc(sales, r));
        return new JxcViews.DocPage(page.getRecords(), page.getTotal(), total(sales, q));
    }

    /** 导出单据列表：最多 {@link #EXPORT_LIMIT} 行，带全部单据的合计 */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DocExport exportDocs(boolean sales, JxcQuery q) {
        return exportDocs(sales, q, null);
    }

    /** 带列头排序（与单据列表一致） */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.DocExport exportDocs(boolean sales, JxcQuery q, SortParam sort) {
        prepare(sales, q, MAX_DAYS);
        Sort order = docSorts(sales).resolve(sort);
        List<JxcViews.DocRow> list = jxcMapper.selectDocList(sales, q, order, EXPORT_LIMIT + 1);
        List<JxcViews.DocRow> rows = new ArrayList<>(list.subList(0, Math.min(list.size(), EXPORT_LIMIT)));
        rows.forEach(r -> fillDoc(sales, r));
        return new JxcViews.DocExport(rows, list.size() > EXPORT_LIMIT, total(sales, q));
    }

    /**
     * 明细可排序的列（与页面显示的列一致）：汇总到底部时只有价税合计、销售金额（进货为扣折让后金额）、成本、毛利，
     * 分摊到各行时另有货款、整单优惠、净额和各调整项；进货没有业务员、成本、运费、坏账
     */
    public static Sorts.Fields detailSorts(boolean sales, boolean bottom) {
        Sorts.Fields fields = Sorts.fields("bizDate", "docNo", "partnerName", "material", "category", "brand", "warehouseName", "qty", "price",
                "taxedAmount", "remark").addIf(sales, "salesmanName");
        if (!bottom) {
            fields.add("goodsAmount", "discount", "amount", "settleDiscount").addIf(sales, "freight", "badDebt");
        }
        return sales ? fields.add("salesAmount", "cost", "profit") : fields.add("amountAfterDiscount");
    }

    /** 单据列表可排序的列 */
    public static Sorts.Fields docSorts(boolean sales) {
        Sorts.Fields fields = Sorts.fields("bizDate", "docNo", "partnerName", "warehouseName", "lineCount", "qty", "goodsAmount", "discount",
                "amount", "taxedAmount", "settleDiscount", "remark");
        return sales ? fields.add("salesmanName", "freight", "badDebt", "salesAmount", "cost", "profit", "margin")
                : fields.add("amountAfterDiscount");
    }

    // ---------------------------------------------------------------- 经营状况

    /**
     * 经营状况：销售及利润走势（按月）、资金流走势（收付款单 + 预收预付款 + 票据托收、贴现、兑付，收票、背书、开票不计入，需要「全部数据」权限）、员工销售情况、客户销售分布
     */
    @DataPermission(table = "scm_trade_doc", deptColumn = "dept_id", userColumn = "create_by")
    public JxcViews.Business business(JxcQuery q) {
        prepare(true, q, MAX_DAYS_LONG);
        List<YearMonth> months = months(q.getBegin(), q.getEnd());

        JxcViews.Summary byMonth = doSummary(true, JxcDimension.MONTH, q);
        Map<String, JxcViews.SummaryRow> monthRows = new HashMap<>();
        byMonth.rows().forEach(r -> monthRows.put(r.getGroupKey(), r));
        List<JxcViews.SummaryRow> trend = new ArrayList<>();
        for (YearMonth ym : months) {
            String key = String.valueOf(period(ym));
            JxcViews.SummaryRow r = monthRows.get(key);
            if (r == null) {
                r = new JxcViews.SummaryRow();
                r.setGroupKey(key);
                fillSummary(true, r);
            }
            trend.add(r);
        }

        List<JxcViews.CashRow> cash = null;
        if (SecurityUtils.getDataScope().all()) {
            Map<Integer, JxcViews.CashRow> byPeriod = new HashMap<>();
            for (YearMonth ym : months) {
                JxcViews.CashRow c = new JxcViews.CashRow();
                c.setPeriod(period(ym));
                c.setReceipt(BigDecimal.ZERO);
                c.setPayment(BigDecimal.ZERO);
                byPeriod.put(c.getPeriod(), c);
            }
            List<JxcViews.CashRow> source = new ArrayList<>(jxcMapper.selectSettlementByMonth(q.getBegin(), q.getEnd()));
            source.addAll(jxcMapper.selectAdvanceByMonth(q.getBegin(), q.getEnd()));
            source.addAll(jxcMapper.selectNoteCashByMonth(q.getBegin(), q.getEnd()));
            for (JxcViews.CashRow r : source) {
                JxcViews.CashRow c = byPeriod.get(r.getPeriod());
                if (c != null) {
                    c.setReceipt(c.getReceipt().add(Decimals.nz(r.getReceipt())));
                    c.setPayment(c.getPayment().add(Decimals.nz(r.getPayment())));
                }
            }
            cash = new ArrayList<>();
            for (YearMonth ym : months) {
                JxcViews.CashRow c = byPeriod.get(period(ym));
                c.setNet(c.getReceipt().subtract(c.getPayment()));
                cash.add(c);
            }
        }

        JxcViews.Summary salesmen = doSummary(true, JxcDimension.SALESMAN, q);
        JxcViews.Summary customers = doSummary(true, JxcDimension.CUSTOMER, q);
        List<JxcViews.SummaryRow> top = new ArrayList<>(customers.rows().subList(0, Math.min(TOP_CUSTOMERS, customers.rows().size())));
        if (customers.rows().size() > TOP_CUSTOMERS) {
            JxcViews.SummaryRow others = new JxcViews.SummaryRow();
            BigDecimal topAmount = Decimals.sum(top, JxcViews.SummaryRow::getNetAmount);
            BigDecimal topSales = Decimals.sum(top, JxcViews.SummaryRow::getSalesAmount);
            BigDecimal topProfit = Decimals.sum(top, JxcViews.SummaryRow::getProfit);
            others.setNetAmount(customers.total().getNetAmount().subtract(topAmount));
            others.setSalesAmount(customers.total().getSalesAmount().subtract(topSales));
            others.setProfit(customers.total().getProfit().subtract(topProfit));
            others.setMargin(Decimals.percent(others.getProfit(), others.getSalesAmount(), 2));
            top.add(others);
        }
        return new JxcViews.Business(byMonth.total(), trend, cash, salesmen.rows(), top, customers.rows().size());
    }

    // ---------------------------------------------------------------- 内部

    private JxcViews.Summary doSummary(boolean sales, JxcDimension dim, JxcQuery q) {
        List<JxcViews.SummaryRow> list = jxcMapper.selectSummary(sales, dim.name(), q, SUMMARY_LIMIT + 1);
        List<JxcViews.SummaryRow> rows = new ArrayList<>(list.subList(0, Math.min(list.size(), SUMMARY_LIMIT)));
        rows.forEach(r -> {
            if (r.getGroupKey() != null && r.getGroupKey().isEmpty()) {
                r.setGroupKey(null);
            }
            fillSummary(sales, r);
        });
        return new JxcViews.Summary(rows, total(sales, q), list.size() > SUMMARY_LIMIT);
    }

    /** 符合条件的全部明细的合计（汇总的合计行、明细和单据列表的合计都取它，口径一致） */
    private JxcViews.SummaryRow total(boolean sales, JxcQuery q) {
        JxcViews.SummaryRow total = jxcMapper.selectTotal(sales, q);
        if (total == null) {
            total = new JxcViews.SummaryRow();
        }
        fillSummary(sales, total);
        return total;
    }

    /**
     * 汇总到底部时的调整行（issue #93）：取合计中的整单优惠、本公司运费、收付款折让、坏账（按商品、类别等筛选时为所选明细分摊的部分，
     * 与汇总一致），只列出有金额的类别；明细行的销售金额（进货为扣折让后金额）之和 + 调整行 = 合计
     */
    static List<AdjustRow> adjustments(boolean sales, boolean bottom, JxcViews.SummaryRow total) {
        if (!bottom) {
            return List.of();
        }
        return AdjustRow.of(sales, total.getDiscount(), total.getDiscountTaxed(), total.getFreight(), total.getSettleDiscount(),
                total.getBadDebt());
    }

    /** 统一精度，计算货款、销售金额、毛利、毛利率、平均单价（口径见 {@link JxcViews.SummaryRow}） */
    static void fillSummary(boolean sales, JxcViews.SummaryRow r) {
        r.setBizQty(Decimals.qty(r.getBizQty()));
        r.setReturnQty(Decimals.qty(r.getReturnQty()));
        r.setNetQty(Decimals.qty(r.getNetQty()));
        r.setBizAmount(Decimals.money(r.getBizAmount()));
        r.setReturnAmount(Decimals.money(r.getReturnAmount()));
        r.setNetAmount(Decimals.money(r.getNetAmount()));
        r.setDiscount(Decimals.money(r.getDiscount()));
        r.setDiscountTaxed(Decimals.money(r.getDiscountTaxed()));
        r.setLineDiscount(Decimals.money(r.getLineDiscount()));
        // 货款由净额 + 整单优惠得出（各自舍入后相加），保证 货款 − 优惠 = 净额
        r.setGoodsAmount(r.getNetAmount().add(r.getDiscount()));
        r.setTaxedAmount(Decimals.money(r.getTaxedAmount()));
        r.setDocCount(r.getDocCount() == null ? 0L : r.getDocCount());
        r.setMissingCost(r.getMissingCost() == null ? 0L : r.getMissingCost());
        r.setAvgPrice(r.getNetQty().signum() == 0 ? null
                : r.getNetAmount().divide(r.getNetQty(), Decimals.PRICE_SCALE, RoundingMode.HALF_UP));
        r.setSettleDiscount(Decimals.money(r.getSettleDiscount()));
        if (sales) {
            r.setCost(Decimals.money(r.getCost()));
            r.setBadDebt(Decimals.money(r.getBadDebt()));
            r.setFreight(Decimals.money(r.getFreight()));
            r.setSalesAmount(salesAmount(r.getNetAmount(), r.getFreight(), r.getSettleDiscount(), r.getBadDebt()));
            r.setProfit(r.getSalesAmount().subtract(r.getCost()));
            r.setMargin(Decimals.percent(r.getProfit(), r.getSalesAmount(), 2));
        } else {
            r.setCost(null);
            r.setMissingCost(null);
            r.setBadDebt(null);
            r.setFreight(null);
            r.setNetAfterDiscount(r.getNetAmount().subtract(r.getSettleDiscount()));
        }
    }

    /** 销售金额 = 净额（扣整单优惠后）− 本公司运费 − 收款折让 − 坏账核销 */
    private static BigDecimal salesAmount(BigDecimal net, BigDecimal freight, BigDecimal settleDiscount, BigDecimal badDebt) {
        return net.subtract(freight).subtract(settleDiscount).subtract(badDebt);
    }

    /**
     * 明细行：bottom 为调整项汇总到底部（行上为优惠前的单价、价税合计、货款，销售金额 = 货款，调整项为 0），
     * 否则调整项按行分摊（销售金额 = 净额 − 运费 − 折让 − 坏账）
     */
    static void fillDetail(boolean sales, boolean bottom, JxcViews.DetailRow r) {
        BigDecimal zero = Decimals.money(BigDecimal.ZERO);
        r.setAmount(Decimals.money(r.getAmount()));
        r.setTaxedAmount(Decimals.money(r.getTaxedAmount()));
        r.setDiscount(Decimals.money(r.getDiscount()));
        r.setLineDiscount(Decimals.money(r.getLineDiscount()));
        r.setGoodsAmount(r.getAmount().add(r.getDiscount()));
        r.setSettleDiscount(Decimals.money(r.getSettleDiscount()));
        if (sales) {
            r.setCost(Decimals.money(r.getCost()));
            r.setBadDebt(Decimals.money(r.getBadDebt()));
            r.setFreight(Decimals.money(r.getFreight()));
        }
        if (bottom) {
            if (r.getGrossPrice() != null) {
                r.setPrice(r.getGrossPrice());
            }
            r.setTaxedAmount(r.getTaxedAmount().add(Decimals.money(r.getDiscountTaxed())));
            r.setDiscount(zero);
            r.setSettleDiscount(zero);
            if (sales) {
                r.setBadDebt(zero);
                r.setFreight(zero);
                r.setSalesAmount(r.getGoodsAmount());
            } else {
                r.setAmountAfterDiscount(r.getGoodsAmount());
            }
        } else if (sales) {
            r.setSalesAmount(salesAmount(r.getAmount(), r.getFreight(), r.getSettleDiscount(), r.getBadDebt()));
        } else {
            r.setAmountAfterDiscount(r.getAmount().subtract(r.getSettleDiscount()));
        }
        if (sales) {
            r.setProfit(r.getSalesAmount().subtract(r.getCost()));
        }
    }

    static void fillDoc(boolean sales, JxcViews.DocRow r) {
        r.setQty(Decimals.qty(r.getQty()));
        r.setAmount(Decimals.money(r.getAmount()));
        r.setTaxedAmount(Decimals.money(r.getTaxedAmount()));
        r.setDiscount(Decimals.money(r.getDiscount()));
        r.setGoodsAmount(r.getAmount().add(r.getDiscount()));
        r.setSettleDiscount(Decimals.money(r.getSettleDiscount()));
        if (sales) {
            r.setCost(Decimals.money(r.getCost()));
            r.setBadDebt(Decimals.money(r.getBadDebt()));
            r.setFreight(Decimals.money(r.getFreight()));
            r.setSalesAmount(salesAmount(r.getAmount(), r.getFreight(), r.getSettleDiscount(), r.getBadDebt()));
            r.setProfit(r.getSalesAmount().subtract(r.getCost()));
            r.setMargin(Decimals.percent(r.getProfit(), r.getSalesAmount(), 2));
            r.setMissingCost(r.getMissingCost() == null ? 0L : r.getMissingCost());
        } else {
            r.setMissingCost(null);
            r.setAmountAfterDiscount(r.getAmount().subtract(r.getSettleDiscount()));
        }
    }

    /** 校验日期范围，把穿透的维度取值转换为筛选条件 */
    static void prepare(boolean sales, JxcQuery q, int maxDays) {
        checkRange(q, maxDays);
        if (!sales) {
            q.setSalesmanId(null);
            q.setRegion(null);
        }
        JxcDimension dim = q.getDim();
        if (dim == null) {
            return;
        }
        if (!dim.supports(sales)) {
            throw new BizException("bi.error.jxcInvalidDimension", dim.name());
        }
        String key = q.getKey();
        if (!StringUtils.hasText(key)) {
            if (dim == JxcDimension.CATEGORY || dim == JxcDimension.BRAND || dim == JxcDimension.REGION || dim == JxcDimension.SALESMAN) {
                q.markNone(dim);
                return;
            }
            throw new BizException("bi.error.jxcInvalidKey", "");
        }
        try {
            switch (dim) {
                case CATEGORY -> q.drillCategory(key);
                case BRAND -> q.setBrand(key);
                case REGION -> q.setRegion(key);
                case CUSTOMER, SUPPLIER -> q.setPartnerId(Long.valueOf(key));
                case SALESMAN -> q.setSalesmanId(Long.valueOf(key));
                case MATERIAL -> q.setMaterialId(Long.valueOf(key));
                case DAY -> narrow(q, LocalDate.parse(key), LocalDate.parse(key));
                case MONTH -> {
                    int p = Integer.parseInt(key);
                    YearMonth ym = YearMonth.of(p / 100, p % 100);
                    narrow(q, ym.atDay(1), ym.atEndOfMonth());
                }
                default -> {
                }
            }
        } catch (NumberFormatException | DateTimeException e) {
            throw new BizException("bi.error.jxcInvalidKey", key);
        }
    }

    static void checkRange(JxcQuery q, int maxDays) {
        checkRange(q.getBegin(), q.getEnd(), maxDays);
    }

    /** 校验日期范围（必填、结束不早于开始、不超过 maxDays 天），返回期间天数 */
    static long checkRange(LocalDate begin, LocalDate end, int maxDays) {
        if (begin == null || end == null) {
            throw new BizException("bi.error.jxcDateRangeRequired");
        }
        if (end.isBefore(begin)) {
            throw new BizException("bi.error.jxcEndBeforeBegin");
        }
        long days = ChronoUnit.DAYS.between(begin, end) + 1;
        if (days > maxDays) {
            throw new BizException("bi.error.jxcDateRangeTooLong", String.valueOf(maxDays));
        }
        return days;
    }

    /** 穿透到某天 / 某月：与原日期范围取交集（没有交集时结果为空） */
    private static void narrow(JxcQuery q, LocalDate begin, LocalDate end) {
        q.setBegin(begin.isAfter(q.getBegin()) ? begin : q.getBegin());
        q.setEnd(end.isBefore(q.getEnd()) ? end : q.getEnd());
        if (q.getEnd().isBefore(q.getBegin())) {
            q.setEnd(q.getBegin().minusDays(1));
        }
    }

    static List<YearMonth> months(LocalDate begin, LocalDate end) {
        List<YearMonth> list = new ArrayList<>();
        for (YearMonth ym = YearMonth.from(begin); !ym.isAfter(YearMonth.from(end)); ym = ym.plusMonths(1)) {
            list.add(ym);
        }
        return list;
    }

    static int period(YearMonth ym) {
        return ym.getYear() * 100 + ym.getMonthValue();
    }
}
