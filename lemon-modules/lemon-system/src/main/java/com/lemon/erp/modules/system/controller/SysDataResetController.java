package com.lemon.erp.modules.system.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.system.dto.DataResetInfo;
import com.lemon.erp.modules.system.dto.DataResetRequest;
import com.lemon.erp.modules.system.dto.DataResetResult;
import com.lemon.erp.modules.system.service.SysDataResetService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 账套初始化（系统管理 → 账套初始化）：清空当前租户的业务数据，可连同基础资料
 */
@RestController
@RequestMapping("/system/data-reset")
@RequiredArgsConstructor
public class SysDataResetController {

    private final SysDataResetService resetService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('sys:dataReset:list')")
    public R<DataResetInfo> info() {
        return R.ok(resetService.info());
    }

    /** 密码在操作日志中隐藏，结果（各表删除的行数）记入操作日志 */
    @PostMapping
    @PreAuthorize("@ss.hasPerm('sys:dataReset:execute')")
    @OperLog(title = "账套初始化", type = OperType.CLEAN) // i18n-ignore 操作日志存库
    public R<DataResetResult> reset(@Validated @RequestBody DataResetRequest req) {
        return R.ok(resetService.reset(req));
    }
}
