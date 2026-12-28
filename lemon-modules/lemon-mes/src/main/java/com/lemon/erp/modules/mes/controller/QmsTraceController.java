package com.lemon.erp.modules.mes.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.modules.mes.dto.QmsTraceViews;
import com.lemon.erp.modules.mes.service.QmsTraceService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 批次追溯
 */
@RestController
@RequestMapping("/qms/trace")
@RequiredArgsConstructor
public class QmsTraceController {

    private final QmsTraceService traceService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('qms:trace:list')")
    public R<QmsTraceViews.Trace> trace(@RequestParam Long materialId, @RequestParam String batchNo) {
        return R.ok(traceService.trace(materialId, batchNo));
    }
}
