package com.lemon.erp.modules.mes.controller;

import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.mes.dto.OpOutsourceRequests;
import com.lemon.erp.modules.mes.dto.OpOutsourceViews;
import com.lemon.erp.modules.mes.entity.MesOpOutsource;
import com.lemon.erp.modules.mes.service.MesOpOutsourceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工序委外
 */
@RestController
@RequestMapping("/mes/op-outsource")
@RequiredArgsConstructor
public class MesOpOutsourceController {

    private final MesOpOutsourceService outsourceService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:list')")
    public R<PageResult<MesOpOutsource>> page(@RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "10") long size,
                                              OpOutsourceRequests.Query query) {
        return R.ok(outsourceService.page(current, size, query));
    }

    /** 加工商在制 */
    @GetMapping("/at-supplier")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:list')")
    public R<PageResult<OpOutsourceViews.AtSupplier>> atSupplier(@RequestParam(defaultValue = "1") long current,
                                                                 @RequestParam(defaultValue = "10") long size, OpOutsourceRequests.Query query) {
        return R.ok(outsourceService.atSupplier(current, size, query));
    }

    /** 可以委外的工序；all 为 true 时包括工艺路线没有设置委外的 */
    @GetMapping("/candidates")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    public R<List<OpOutsourceViews.Candidate>> candidates(@RequestParam(required = false) Long supplierId,
                                                          @RequestParam(required = false) String keyword,
                                                          @RequestParam(defaultValue = "false") boolean all,
                                                          @RequestParam(required = false) Long excludeOrderId) {
        return R.ok(outsourceService.candidates(supplierId, keyword, all, excludeOrderId));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:list')")
    public R<MesOpOutsource> detail(@PathVariable Long id) {
        return R.ok(outsourceService.detail(id));
    }

    @PostMapping
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    @OperLog(title = "工序委外", type = OperType.INSERT) // i18n-ignore
    public R<Long> create(@Valid @RequestBody OpOutsourceRequests.Save req) {
        return R.ok(outsourceService.create(req));
    }

    @PutMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    @OperLog(title = "工序委外", type = OperType.UPDATE) // i18n-ignore
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody OpOutsourceRequests.Save req) {
        outsourceService.update(id, req);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    @OperLog(title = "工序委外", type = OperType.DELETE) // i18n-ignore
    public R<Void> delete(@PathVariable Long id) {
        outsourceService.delete(id);
        return R.ok();
    }

    /** 提交：data 为 true 表示已进入审批 */
    @PostMapping("/{id}/submit")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    @OperLog(title = "工序委外-提交", type = OperType.UPDATE) // i18n-ignore
    public R<Boolean> submit(@PathVariable Long id) {
        return R.ok(outsourceService.submit(id));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:add')")
    @OperLog(title = "工序委外-关闭", type = OperType.UPDATE) // i18n-ignore
    public R<Void> close(@PathVariable Long id) {
        outsourceService.close(id);
        return R.ok();
    }

    /** 发出，返回收发单号 */
    @PostMapping("/{id}/send")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:move')")
    @OperLog(title = "工序委外-发出", type = OperType.INSERT) // i18n-ignore
    public R<String> send(@PathVariable Long id, @Valid @RequestBody OpOutsourceRequests.Move req) {
        return R.ok(outsourceService.send(id, req));
    }

    /** 收回，返回收发单号 */
    @PostMapping("/{id}/receive")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:move')")
    @OperLog(title = "工序委外-收回", type = OperType.INSERT) // i18n-ignore
    public R<String> receive(@PathVariable Long id, @Valid @RequestBody OpOutsourceRequests.Move req) {
        return R.ok(outsourceService.receive(id, req));
    }

    /** 撤销收发记录 */
    @DeleteMapping("/log/{logId}")
    @PreAuthorize("@ss.hasPerm('mes:opOutsource:move')")
    @OperLog(title = "工序委外-撤销收发", type = OperType.DELETE) // i18n-ignore
    public R<Void> revoke(@PathVariable Long logId) {
        outsourceService.revoke(logId);
        return R.ok();
    }
}
