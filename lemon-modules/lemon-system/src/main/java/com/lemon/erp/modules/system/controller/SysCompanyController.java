package com.lemon.erp.modules.system.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.company.AccountingStandard;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.system.dto.CompanyRequest;
import com.lemon.erp.modules.system.dto.CompanyView;
import com.lemon.erp.modules.system.service.SysCompanyService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 企业信息（按租户）。其他页面需要的企业名称、税号等随当前用户信息（/auth/info 的 company）返回，不需要本页面的权限
 */
@RestController
@RequestMapping("/system/company")
@RequiredArgsConstructor
public class SysCompanyController {

    private final SysCompanyService companyService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('sys:company:list')")
    public R<CompanyView> get() {
        return R.ok(companyService.view());
    }

    /** 能否切换到指定的会计制度（已有凭证等账务数据时不能切换） */
    @GetMapping("/standard-check")
    @PreAuthorize("@ss.hasPerm('sys:company:edit')")
    public R<CompanyView.StandardCheck> standardCheck(@RequestParam AccountingStandard standard) {
        return R.ok(companyService.checkStandard(standard));
    }

    @PutMapping
    @PreAuthorize("@ss.hasPerm('sys:company:edit')")
    @OperLog(title = "企业信息", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<CompanyView> save(@Valid @RequestBody CompanyRequest req) {
        companyService.save(req);
        return R.ok(companyService.view());
    }
}
