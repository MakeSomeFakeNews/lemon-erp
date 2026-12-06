package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.enums.EnableStatus;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.company.AccountingStandardHandler;
import com.lemon.erp.modules.fin.entity.FinAccount;
import com.lemon.erp.modules.fin.entity.FinAccountRule;
import com.lemon.erp.modules.fin.entity.FinCashAccount;
import com.lemon.erp.modules.fin.entity.FinIoCategory;
import com.lemon.erp.modules.fin.mapper.FinAccountMapper;
import com.lemon.erp.modules.fin.mapper.FinAccountRuleMapper;
import com.lemon.erp.modules.fin.mapper.FinCashAccountMapper;
import com.lemon.erp.modules.fin.mapper.FinIoCategoryMapper;
import com.lemon.erp.modules.fin.model.AccountCategory;
import com.lemon.erp.modules.fin.model.AccountCodes;
import com.lemon.erp.modules.fin.model.AccountDirection;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 会计科目模板：按会计制度预置的科目表（resources/fin/account-templates/{制度}.txt）。
 * 切换会计制度（企业信息）时重新初始化科目表：只能在还没有凭证、科目期初和使用了科目的业务单据时进行；
 * 原科目表整体替换为所选制度的模板，凭证科目设置恢复默认，资金账户、收支类别的科目按编码换算后对应到新科目
 * （资金账户的科目在新模板中没有时按原名称新建），对应不上的收支类别清空科目
 */
@Service
@RequiredArgsConstructor
public class FinAccountTemplateService implements AccountingStandardHandler {

    private static final String TEMPLATE_PATH = "fin/account-templates/%s.txt";

    private final FinAccountMapper accountMapper;
    private final FinAccountRuleMapper ruleMapper;
    private final FinCashAccountMapper cashAccountMapper;
    private final FinIoCategoryMapper ioCategoryMapper;
    private final FinAccountService accountService;

    /** 模板中的一个科目 */
    public record TemplateAccount(String code, String name, AccountCategory category, AccountDirection direction, String auxItems) {
    }

    /** 某个会计制度的预置科目，按编码排序（上级在前） */
    public static List<TemplateAccount> template(AccountingStandard standard) {
        ClassPathResource resource = new ClassPathResource(String.format(TEMPLATE_PATH, standard.name()));
        String text;
        try (var in = resource.getInputStream()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<TemplateAccount> list = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String s = line.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            String[] f = s.split("\\|");
            list.add(new TemplateAccount(f[0], f[1], AccountCategory.valueOf(f[2]), AccountDirection.valueOf(f[3]), f.length > 4 ? f[4] : null));
        }
        list.sort((a, b) -> a.code().compareTo(b.code()));
        return list;
    }

    @Override
    public void checkStandardChange(AccountingStandard target) {
        if (accountMapper.countUsedInBooks() > 0) {
            throw new BizException("fin.error.standardChangeAccountsUsed");
        }
    }

    /** 按所选制度重新初始化科目表（与保存企业信息同一事务，调用前已 {@link #checkStandardChange}） */
    @Override
    @Transactional
    public void applyStandardChange(AccountingStandard target) {
        checkStandardChange(target);
        AccountingStandard from = accountService.standard();
        Map<Long, FinAccount> old = accountMapper.selectList(Wrappers.emptyWrapper()).stream()
                .collect(Collectors.toMap(FinAccount::getId, Function.identity()));
        // 凭证科目设置全部恢复默认（预置科目按新制度换算）
        ruleMapper.delete(Wrappers.<FinAccountRule>lambdaQuery().gt(FinAccountRule::getId, 0));
        accountMapper.delete(Wrappers.<FinAccount>lambdaQuery().gt(FinAccount::getId, 0));
        Map<String, FinAccount> created = new HashMap<>();
        for (TemplateAccount t : template(target)) {
            insert(t.code(), t.name(), t.category(), t.direction(), t.auxItems(), created);
        }

        for (FinCashAccount c : cashAccountMapper.selectList(Wrappers.emptyWrapper())) {
            FinAccount was = old.get(c.getAccountId());
            String code = was == null ? null : AccountCodes.convert(from, target, was.getCode());
            FinAccount now = code == null ? null : created.get(code);
            if (now == null && was != null && created.containsKey(parentCode(code))) {
                // 资金账户绑定的是自己增加的明细科目（如某个银行）：在新科目表中按原名称新建
                now = insert(code, was.getName(), was.getCategory(), was.getDirection(), null, created);
            }
            if (now == null) {
                cashAccountMapper.deleteById(c.getId());
            } else {
                cashAccountMapper.update(Wrappers.<FinCashAccount>lambdaUpdate().set(FinCashAccount::getAccountId, now.getId())
                        .eq(FinCashAccount::getId, c.getId()));
            }
        }
        for (FinIoCategory c : ioCategoryMapper.selectList(Wrappers.emptyWrapper())) {
            FinAccount was = c.getAccountId() == null ? null : old.get(c.getAccountId());
            FinAccount now = was == null ? null : created.get(AccountCodes.convert(from, target, was.getCode()));
            ioCategoryMapper.update(Wrappers.<FinIoCategory>lambdaUpdate().set(FinIoCategory::getAccountId, now == null ? null : now.getId())
                    .eq(FinIoCategory::getId, c.getId()));
        }
    }

    private FinAccount insert(String code, String name, AccountCategory category, AccountDirection direction, String auxItems,
                              Map<String, FinAccount> created) {
        FinAccount a = new FinAccount();
        a.setCode(code);
        a.setName(name);
        FinAccount parent = created.get(parentCode(code));
        a.setParentId(parent == null ? 0L : parent.getId());
        a.setCategory(category);
        a.setDirection(direction);
        a.setStatus(EnableStatus.ENABLED);
        a.setAuxItems(auxItems);
        accountMapper.insert(a);
        created.put(code, a);
        return a;
    }

    private static String parentCode(String code) {
        return code == null || code.length() <= 4 ? null : code.substring(0, code.length() - 2);
    }
}
