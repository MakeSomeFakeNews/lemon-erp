package com.lemon.erp.modules.system.service;

import com.lemon.erp.framework.tenant.TenantInitializer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 新租户的企业信息：企业名称默认取租户名称，一般纳税人，会计制度与平台相同（科目表从平台复制）
 */
@Component
@RequiredArgsConstructor
public class SysCompanyTenantInitializer implements TenantInitializer {

    private final SysCompanyService companyService;

    @Override
    public void initialize(Context context) {
        companyService.initTenant(context.tenantName());
    }
}
