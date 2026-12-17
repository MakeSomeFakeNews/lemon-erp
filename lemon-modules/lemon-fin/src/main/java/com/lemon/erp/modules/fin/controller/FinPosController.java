package com.lemon.erp.modules.fin.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.fin.dto.PosCheckout;
import com.lemon.erp.modules.fin.service.FinPosService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/fin/pos")
@RequiredArgsConstructor
public class FinPosController {
    private final FinPosService service;

    @PostMapping
    @PreAuthorize("@ss.hasPerm('scm:salesOut:list') and @ss.hasPerm('scm:salesOut:add') "
            + "and @ss.hasPerm('fin:receipt:add') and @ss.hasPerm('fin:receipt:list')")
    @OperLog(title = "POS", type = OperType.INSERT)
    public R<PosCheckout.Ticket> checkout(@Valid @RequestBody PosCheckout req) {
        return R.ok(service.checkout(req));
    }

    @GetMapping("/{docId}")
    @PreAuthorize("@ss.hasPerm('scm:salesOut:list') and @ss.hasPerm('fin:receipt:list')")
    public R<PosCheckout.Ticket> ticket(@PathVariable Long docId) {
        return R.ok(service.ticket(docId));
    }
}
