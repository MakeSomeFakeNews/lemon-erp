package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.cache.CacheService;
import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.company.AccountingStandardHandler;
import com.lemon.erp.framework.company.CompanyProfile;
import com.lemon.erp.framework.company.CompanyProfileProvider;
import com.lemon.erp.framework.company.TaxpayerType;
import com.lemon.erp.framework.data.Queries;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.modules.system.dto.CompanyRequest;
import com.lemon.erp.modules.system.dto.CompanyView;
import com.lemon.erp.modules.system.entity.SysCompany;
import com.lemon.erp.modules.system.mapper.SysCompanyMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * 企业基本信息：每个租户一行（sys_company），按租户缓存；实现 framework 的 {@link CompanyProfileProvider}，供各模块统一读取。
 * <ul>
 *   <li>企业名称未填写时，打印抬头等使用租户名称（未开启 SaaS 模式时为空，前端再取系统名称）</li>
 *   <li>纳税人类型可以随时修改，只影响之后的业务（出入库、应收应付单在生成时记录当时的类型，见 docs/development.md「企业信息」）</li>
 *   <li>会计制度只能在没有凭证等账务数据时切换，切换时由财务模块按所选制度重新初始化科目表（{@link AccountingStandardHandler}）</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SysCompanyService implements CompanyProfileProvider {

    /** 缓存：按租户 */
    public static final String CACHE_KEY = "company:";
    private static final Duration CACHE_TTL = Duration.ofHours(12);

    private final SysCompanyMapper companyMapper;
    private final SysTenantLookup tenantLookup;
    private final CacheService cache;
    /** 财务模块实现，依赖本服务，延迟获取避免循环依赖 */
    private final ObjectProvider<AccountingStandardHandler> standardHandlers;

    @Override
    public CompanyProfile current() {
        SysCompany c = load();
        return c == null ? CompanyProfile.defaults() : toProfile(c);
    }

    @Override
    public String companyName() {
        String name = current().name();
        return StringUtils.hasText(name) ? name : fallbackName();
    }

    /** 企业信息页面 */
    public CompanyView view() {
        return CompanyView.of(current(), fallbackName());
    }

    /** 当前用户信息中带的企业信息：名称为显示用的名称（未填写时为租户名称） */
    public CompanyProfile display() {
        CompanyProfile p = current();
        return new CompanyProfile(companyName(), p.taxNo(), p.legalPerson(), p.address(), p.phone(), p.bankName(), p.bankAccount(),
                p.taxpayerType(), p.accountingStandard());
    }

    /** 能否切换到 target 会计制度（页面提示用），与当前相同时可以 */
    public CompanyView.StandardCheck checkStandard(AccountingStandard target) {
        if (target == current().accountingStandard()) {
            return new CompanyView.StandardCheck(true, null);
        }
        try {
            standardHandlers.orderedStream().forEach(h -> h.checkStandardChange(target));
            return new CompanyView.StandardCheck(true, null);
        } catch (BizException e) {
            return new CompanyView.StandardCheck(false, e.getLocalizedMessage());
        }
    }

    /**
     * 保存：会计制度变化时先由各模块校验（如已有凭证时不能切换），再处理（重新初始化科目表），与保存在同一事务
     */
    @Transactional(rollbackFor = Exception.class)
    public void save(CompanyRequest req) {
        SysCompany row = load();
        AccountingStandard old = row == null ? AccountingStandard.ENTERPRISE : row.getAccountingStandard();
        if (req.accountingStandard() != old) {
            standardHandlers.orderedStream().forEach(h -> h.checkStandardChange(req.accountingStandard()));
            standardHandlers.orderedStream().forEach(h -> h.applyStandardChange(req.accountingStandard()));
        }
        SysCompany c = row == null ? new SysCompany() : row;
        c.setName(trim(req.name()));
        c.setTaxNo(req.taxNo() == null || req.taxNo().isBlank() ? null : req.taxNo().trim().toUpperCase(Locale.ROOT));
        c.setLegalPerson(trim(req.legalPerson()));
        c.setAddress(trim(req.address()));
        c.setPhone(trim(req.phone()));
        c.setBankName(trim(req.bankName()));
        c.setBankAccount(trim(req.bankAccount()));
        c.setTaxpayerType(req.taxpayerType());
        c.setAccountingStandard(req.accountingStandard());
        if (row == null) {
            companyMapper.insert(c);
        } else {
            // 清空的字段也要更新（updateById 不更新 null 字段）
            companyMapper.update(null, Wrappers.<SysCompany>lambdaUpdate()
                    .set(SysCompany::getTaxpayerType, c.getTaxpayerType())
                    .set(SysCompany::getAccountingStandard, c.getAccountingStandard())
                    .set(SysCompany::getUpdateTime, LocalDateTime.now())
                    .set(SysCompany::getName, c.getName())
                    .set(SysCompany::getTaxNo, c.getTaxNo())
                    .set(SysCompany::getLegalPerson, c.getLegalPerson())
                    .set(SysCompany::getAddress, c.getAddress())
                    .set(SysCompany::getPhone, c.getPhone())
                    .set(SysCompany::getBankName, c.getBankName())
                    .set(SysCompany::getBankAccount, c.getBankAccount())
                    .eq(SysCompany::getId, c.getId()));
        }
        evict();
    }

    /**
     * 新租户的企业信息：名称为租户名称，一般纳税人，会计制度与平台相同（新租户的科目表从平台复制）
     */
    void initTenant(String tenantName) {
        AccountingStandard standard = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, this::current).accountingStandard();
        SysCompany c = new SysCompany();
        c.setName(tenantName);
        c.setTaxpayerType(TaxpayerType.GENERAL);
        c.setAccountingStandard(standard);
        companyMapper.insert(c);
        evict();
    }

    private SysCompany load() {
        String key = cacheKey();
        SysCompany cached = cache.get(key, SysCompany.class);
        if (cached != null) {
            return cached;
        }
        SysCompany c = Queries.first(companyMapper, Wrappers.<SysCompany>lambdaQuery().orderByAsc(SysCompany::getId));
        if (c != null) {
            cache.set(key, c, CACHE_TTL);
        }
        return c;
    }

    private String fallbackName() {
        return tenantLookup.isEnabled() ? tenantLookup.currentTenantName() : null;
    }

    private static CompanyProfile toProfile(SysCompany c) {
        return new CompanyProfile(c.getName(), c.getTaxNo(), c.getLegalPerson(), c.getAddress(), c.getPhone(), c.getBankName(),
                c.getBankAccount(), c.getTaxpayerType() == null ? TaxpayerType.GENERAL : c.getTaxpayerType(),
                c.getAccountingStandard() == null ? AccountingStandard.ENTERPRISE : c.getAccountingStandard());
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cacheKey() {
        Long tenant = TenantContext.get();
        return CACHE_KEY + (tenant == null ? TenantContext.PLATFORM_TENANT_ID : tenant);
    }

    /** 立即清理一次，有事务时提交后再清理一次 */
    private void evict() {
        String key = cacheKey();
        cache.delete(key);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.delete(key);
                }
            });
        }
    }
}
