package com.lemon.erp.modules.mes.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.mes.dto.ShiftRequest;
import com.lemon.erp.modules.mes.dto.ShiftView;
import com.lemon.erp.modules.mes.entity.MesShift;
import com.lemon.erp.modules.mes.service.MesShiftService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 生产班次
 */
@RestController
@RequestMapping("/mes/shift")
@RequiredArgsConstructor
public class MesShiftController {

    private final MesShiftService shiftService;

    /** 登录即可访问：全部班次 */
    @GetMapping
    public R<List<MesShift>> list() {
        return R.ok(shiftService.list());
    }

    /** 登录即可访问：报工时工作中心的班次、默认班次和报工日期；shiftId 为派工指定的班次 */
    @GetMapping("/current")
    public R<ShiftView> current(@RequestParam(required = false) Long workCenterId, @RequestParam(required = false) Long shiftId) {
        return R.ok(shiftService.current(workCenterId, shiftId, LocalDateTime.now()));
    }

    /** 整体保存 */
    @PutMapping
    @PreAuthorize("@ss.hasPerm('mes:wc:edit')")
    @OperLog(title = "生产班次", type = OperType.UPDATE) // i18n-ignore
    public R<Void> save(@Valid @RequestBody ShiftRequest req) {
        shiftService.save(req);
        return R.ok();
    }
}
