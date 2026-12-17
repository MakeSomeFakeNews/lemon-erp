package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.finance.BaseCurrencyProvider;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.fin.entity.FinCurrency;
import com.lemon.erp.modules.fin.mapper.FinCurrencyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class FinBaseCurrency implements BaseCurrencyProvider {
    private final FinCurrencyMapper mapper;
    // 账套开通后本位币不可变。仅缓存编码，登录时重新读取可编辑的显示符号。
    private final Map<Long, String> codes = new ConcurrentHashMap<>();

    @Override
    public Currency current() {
        var rows = mapper.selectList(Wrappers.<FinCurrency>lambdaQuery().eq(FinCurrency::getIsBase, 1));
        if (rows.size() != 1) throw new BizException("fin.error.invalidBaseCurrency");
        var c = rows.get(0);
        return new Currency(c.getCode(), c.getSymbol());
    }

    @Override
    public String code() {
        return codes.computeIfAbsent(TenantContext.currentOrPlatform(), id -> current().code());
    }
}
