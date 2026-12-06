package com.lemon.erp.modules.fin.service;

import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.modules.fin.dto.AccountSum;
import com.lemon.erp.modules.fin.dto.FinancialRowAccount;
import com.lemon.erp.modules.fin.dto.FinancialRow;
import com.lemon.erp.modules.fin.entity.FinAccount;
import com.lemon.erp.modules.fin.model.AccountCategory;
import com.lemon.erp.modules.fin.model.AccountDirection;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * 报表模板：按行定义取数规则，计算各列金额。
 * <ul>
 *   <li>科目行：编码以所列前缀开头的末级科目，按行的方向取余额（借方行 = 借 - 贷，贷方行 = 贷 - 借）；
 *       每个科目只计入第一个匹配的科目行，所以备抵科目（累计折旧等）写在主科目之后也不会重复</li>
 *   <li>兜底：科目行可以收纳某些类别中没有被任何行匹配的科目（如其他流动资产），保证报表平衡</li>
 *   <li>其中项：只展示，不占用科目</li>
 *   <li>合计行：其他行相加减</li>
 * </ul>
 */
final class FinancialTemplate {

    enum Kind { TITLE, ACCOUNT, SUB, TOTAL }

    static final class Row {
        final Kind kind;
        final String key;
        final String name;
        final int level;
        final boolean bold;
        final boolean credit;
        final List<String> prefixes;
        final List<String> sumKeys;
        final Set<AccountCategory> catchCategories = new HashSet<>();
        AccountDirection catchDirection;
        String note;

        Row(Kind kind, String key, String name, int level, boolean bold, boolean credit, List<String> prefixes, List<String> sumKeys) {
            this.kind = kind;
            this.key = key;
            this.name = name;
            this.level = level;
            this.bold = bold;
            this.credit = credit;
            this.prefixes = prefixes;
            this.sumKeys = sumKeys;
        }
    }

    /** 计算结果：报表行与按行标识取值（用于指标） */
    record Result(List<FinancialRow> rows, Map<String, BigDecimal[]> values, int nextLineNo) {

        BigDecimal get(String key, int column) {
            BigDecimal[] v = values.get(key);
            return v == null ? BigDecimal.ZERO : v[column];
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private boolean credit;

    /** 之后添加的科目行的方向 */
    FinancialTemplate side(boolean credit) {
        this.credit = credit;
        return this;
    }

    FinancialTemplate title(String name) {
        rows.add(new Row(Kind.TITLE, null, name, 0, true, credit, List.of(), List.of()));
        return this;
    }

    FinancialTemplate acc(String key, String name, String... prefixes) {
        return acc(key, name, 1, false, credit, prefixes);
    }

    FinancialTemplate acc(String key, String name, int level, boolean bold, boolean credit, String... prefixes) {
        rows.add(new Row(Kind.ACCOUNT, key, name, level, bold, credit, List.of(prefixes), List.of()));
        return this;
    }

    FinancialTemplate sub(String key, String name, String... prefixes) {
        rows.add(new Row(Kind.SUB, key, name, 2, false, credit, List.of(prefixes), List.of()));
        return this;
    }

    /** 合计行：keys 中以 - 开头的表示减去 */
    FinancialTemplate total(String key, String name, int level, boolean bold, String... keys) {
        rows.add(new Row(Kind.TOTAL, key, name, level, bold, credit, List.of(), List.of(keys)));
        return this;
    }

    /** 上一行收纳这些类别中未被匹配的科目 */
    FinancialTemplate catchAll(AccountCategory... categories) {
        last().catchCategories.addAll(Arrays.asList(categories));
        return this;
    }

    /** 上一行只收纳该余额方向的未匹配科目 */
    FinancialTemplate catchDirection(AccountDirection direction) {
        last().catchDirection = direction;
        return this;
    }

    /** 上一行的取数说明补充 */
    FinancialTemplate note(String note) {
        last().note = note;
        return this;
    }

    private Row last() {
        return rows.get(rows.size() - 1);
    }

    /**
     * @param leaves      末级科目
     * @param columns     各列的科目发生额（已按期间汇总）
     * @param firstLineNo 第一行的行次
     */
    Result evaluate(List<FinAccount> leaves, List<Map<Long, AccountSum>> columns, int firstLineNo) {
        return evaluate(leaves, columns, firstLineNo, UnaryOperator.identity());
    }

    /**
     * @param code 模板中的科目编码前缀（按企业会计准则）换算为当前会计制度下的编码，见 AccountCodes
     */
    Result evaluate(List<FinAccount> leaves, List<Map<Long, AccountSum>> columns, int firstLineNo, UnaryOperator<String> code) {
        int n = columns.size();
        Map<Row, List<String>> prefixes = new HashMap<>();
        for (Row row : rows) {
            prefixes.put(row, row.prefixes.stream().map(code).distinct().toList());
        }
        Set<Long> used = new HashSet<>();
        Map<Row, List<FinAccount>> matched = new HashMap<>();
        // 第一遍：按前缀匹配，先到先得
        for (Row row : rows) {
            if (row.kind == Kind.ACCOUNT) {
                List<FinAccount> list = new ArrayList<>();
                for (FinAccount a : leaves) {
                    if (!used.contains(a.getId()) && prefixes.get(row).stream().anyMatch(p -> a.getCode().startsWith(p))) {
                        used.add(a.getId());
                        list.add(a);
                    }
                }
                matched.put(row, list);
            }
        }
        // 第二遍：兜底收纳未匹配的科目
        for (Row row : rows) {
            if (row.kind == Kind.ACCOUNT && !row.catchCategories.isEmpty()) {
                for (FinAccount a : leaves) {
                    if (!used.contains(a.getId()) && row.catchCategories.contains(a.getCategory())
                            && (row.catchDirection == null || row.catchDirection == a.getDirection())) {
                        used.add(a.getId());
                        matched.get(row).add(a);
                    }
                }
            }
        }
        Map<String, BigDecimal[]> values = new LinkedHashMap<>();
        Map<String, Integer> lineNos = new HashMap<>();
        List<FinancialRow> result = new ArrayList<>();
        int lineNo = firstLineNo;
        // 行名、取数说明返回给前端显示，按请求语言翻译（计算只用 key，不依赖名称）
        for (Row row : rows) {
            if (row.kind == Kind.TITLE) {
                result.add(new FinancialRow(null, Messages.get(row.name), row.level, true, true, null, null, null));
                continue;
            }
            BigDecimal[] v = zeros(n);
            List<FinancialRowAccount> accounts = null;
            String formula;
            if (row.kind == Kind.TOTAL) {
                List<String> parts = new ArrayList<>();
                for (String k : row.sumKeys) {
                    boolean minus = k.startsWith("-");
                    String key = minus ? k.substring(1) : k;
                    BigDecimal[] x = values.get(key);
                    for (int i = 0; i < n; i++) {
                        v[i] = minus ? v[i].subtract(x[i]) : v[i].add(x[i]);
                    }
                    parts.add((parts.isEmpty() ? (minus ? "-" : "") : (minus ? " - " : " + ")) + lineNos.get(key));
                }
                formula = Messages.get("fin.text.line", String.join("", parts));
            } else {
                List<FinAccount> list = row.kind == Kind.SUB
                        ? leaves.stream().filter(a -> prefixes.get(row).stream().anyMatch(p -> a.getCode().startsWith(p))).toList()
                        : matched.get(row);
                accounts = new ArrayList<>();
                for (FinAccount a : list.stream().sorted(Comparator.comparing(FinAccount::getCode)).toList()) {
                    List<BigDecimal> av = new ArrayList<>(n);
                    boolean nonZero = false;
                    for (int i = 0; i < n; i++) {
                        BigDecimal x = net(columns.get(i).get(a.getId()), row.credit);
                        av.add(x);
                        v[i] = v[i].add(x);
                        nonZero |= x.signum() != 0;
                    }
                    if (nonZero) {
                        accounts.add(new FinancialRowAccount(a.getId(), a.getCode(), a.getName(), av));
                    }
                }
                formula = formula(row, prefixes.get(row));
            }
            values.put(row.key, v);
            lineNos.put(row.key, lineNo);
            result.add(new FinancialRow(lineNo++, Messages.get(row.name), row.level, row.bold, false, formula, List.of(v), accounts));
        }
        return new Result(result, values, lineNo);
    }

    private static String formula(Row row, List<String> prefixes) {
        boolean zh = Messages.isDefaultLanguage();
        String listSep = zh ? "、" : ", ";
        StringBuilder sb = new StringBuilder();
        if (!prefixes.isEmpty()) {
            String codes = String.join(listSep, prefixes);
            sb.append(row.credit ? Messages.get("fin.text.creditBalanceAccounts", codes) : Messages.get("fin.text.debitBalanceAccounts", codes));
        }
        if (!row.catchCategories.isEmpty()) {
            String categories = row.catchCategories.stream().sorted().map(c -> Messages.get(categoryLabel(c))).collect(Collectors.joining(listSep));
            sb.append(sb.isEmpty() ? "" : zh ? "，" : ", ");
            if (row.catchDirection == null) {
                sb.append(Messages.get("fin.text.otherUnlistedAccounts", categories));
            } else if (row.catchDirection == AccountDirection.CREDIT) {
                sb.append(Messages.get("fin.text.otherUnlistedAccountsCreditAccounts", categories));
            } else {
                sb.append(Messages.get("fin.text.otherUnlistedAccountsDebitAccounts", categories));
            }
        }
        if (row.note != null) {
            sb.append(sb.isEmpty() ? "" : zh ? "；" : "; ").append(Messages.get(row.note));
        }
        return sb.toString();
    }

    private static String categoryLabel(AccountCategory c) {
        return switch (c) {
            case ASSET -> "fin.label.asset";
            case LIABILITY -> "fin.label.liability";
            case EQUITY -> "fin.label.ownersEquity";
            case COST -> "fin.label.cost";
            case PROFIT -> "fin.label.profitLoss";
        };
    }

    /** 借方行 = 借 - 贷，贷方行 = 贷 - 借 */
    private static BigDecimal net(AccountSum s, boolean credit) {
        if (s == null) {
            return BigDecimal.ZERO;
        }
        return credit ? s.getCredit().subtract(s.getDebit()) : s.getDebit().subtract(s.getCredit());
    }

    private static BigDecimal[] zeros(int n) {
        BigDecimal[] a = new BigDecimal[n];
        Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }
}
