package com.lemon.erp.modules.mes.controller;

import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.mes.dto.EquipmentCheckRequests;
import com.lemon.erp.modules.mes.dto.EquipmentCheckViews;
import com.lemon.erp.modules.mes.entity.MesCheckItem;
import com.lemon.erp.modules.mes.entity.MesEquipmentCheck;
import com.lemon.erp.modules.mes.service.MesEquipmentCheckService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.List;

/**
 * 设备点检
 */
@RestController
@RequestMapping("/mes/equipment-check")
@RequiredArgsConstructor
public class MesEquipmentCheckController {

    private final MesEquipmentCheckService checkService;

    /** 点检记录 */
    @GetMapping
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:list')")
    public R<PageResult<MesEquipmentCheck>> page(@RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "10") long size,
                                                 EquipmentCheckRequests.Query query) {
        return R.ok(checkService.page(current, size, query));
    }

    /** 当天点检情况 */
    @GetMapping("/today")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:list') or @ss.hasPerm('mes:eqCheck:add')")
    public R<List<EquipmentCheckViews.Today>> today(@RequestParam(required = false) String keyword, @RequestParam(required = false) Long workCenterId) {
        return R.ok(checkService.today(keyword, workCenterId));
    }

    /** 月度点检表，month 如 2026-12 */
    @GetMapping("/month")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:list')")
    public R<List<EquipmentCheckViews.MonthRow>> month(@RequestParam @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                                                       @RequestParam(required = false) Long workCenterId) {
        return R.ok(checkService.month(month, workCenterId));
    }

    /** 点检表单：equipmentId 或扫描的设备编码 code */
    @GetMapping("/form")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:add')")
    public R<EquipmentCheckViews.Form> form(@RequestParam(required = false) Long equipmentId, @RequestParam(required = false) String code) {
        return R.ok(checkService.form(equipmentId, code));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:list')")
    public R<MesEquipmentCheck> detail(@PathVariable Long id) {
        return R.ok(checkService.detail(id));
    }

    /** 提交点检，返回记录 ID */
    @PostMapping
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:add')")
    @OperLog(title = "设备点检", type = OperType.INSERT) // i18n-ignore
    public R<Long> submit(@Valid @RequestBody EquipmentCheckRequests.Submit req) {
        return R.ok(checkService.submit(req));
    }

    @GetMapping("/items/{equipmentId}")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:setup')")
    public R<List<MesCheckItem>> items(@PathVariable Long equipmentId) {
        return R.ok(checkService.items(equipmentId));
    }

    @PutMapping("/items/{equipmentId}")
    @PreAuthorize("@ss.hasPerm('mes:eqCheck:setup')")
    @OperLog(title = "设备点检-项目设置", type = OperType.UPDATE) // i18n-ignore
    public R<Void> saveItems(@PathVariable Long equipmentId, @Valid @RequestBody EquipmentCheckRequests.Items req) {
        checkService.saveItems(equipmentId, req);
        return R.ok();
    }
}
