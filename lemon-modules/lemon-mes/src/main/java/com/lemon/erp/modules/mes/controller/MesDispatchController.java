package com.lemon.erp.modules.mes.controller;

import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.mes.dto.DispatchCandidate;
import com.lemon.erp.modules.mes.dto.DispatchRequests;
import com.lemon.erp.modules.mes.entity.MesDispatch;
import com.lemon.erp.modules.mes.service.MesDispatchService;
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
 * 派工与我的任务
 */
@RestController
@RequestMapping("/mes/dispatch")
@RequiredArgsConstructor
public class MesDispatchController {

    private final MesDispatchService dispatchService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('mes:dispatch:list')")
    public R<PageResult<MesDispatch>> page(@RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "10") long size,
                                           DispatchRequests.Query query) {
        return R.ok(dispatchService.page(current, size, query));
    }

    /** 可以派工的工序（最多 200 道，按计划开工日期） */
    @GetMapping("/candidates")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:list')")
    public R<List<DispatchCandidate>> candidates(@RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) Long workCenterId) {
        return R.ok(dispatchService.candidates(keyword, workCenterId));
    }

    @PostMapping
    @PreAuthorize("@ss.hasPerm('mes:dispatch:edit')")
    @OperLog(title = "派工", type = OperType.INSERT) // i18n-ignore
    public R<Void> create(@Valid @RequestBody DispatchRequests.Save req) {
        dispatchService.create(req);
        return R.ok();
    }

    @PutMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:edit')")
    @OperLog(title = "派工", type = OperType.UPDATE) // i18n-ignore
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody DispatchRequests.Line req) {
        dispatchService.update(id, req);
        return R.ok();
    }

    /** 取消派工 */
    @DeleteMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:edit')")
    @OperLog(title = "派工-取消", type = OperType.DELETE) // i18n-ignore
    public R<Void> cancel(@PathVariable Long id) {
        dispatchService.cancel(id);
        return R.ok();
    }

    /** 派给本人或本人所在班组的任务 */
    @GetMapping("/mine")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:mine')")
    public R<PageResult<MesDispatch>> mine(@RequestParam(defaultValue = "1") long current, @RequestParam(defaultValue = "10") long size,
                                           @RequestParam(defaultValue = "false") boolean done, @RequestParam(required = false) String keyword) {
        return R.ok(dispatchService.mine(current, size, done, keyword));
    }

    @GetMapping("/mine/{id}")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:mine')")
    public R<MesDispatch> myTask(@PathVariable Long id) {
        return R.ok(dispatchService.myTask(id));
    }

    @PostMapping("/mine/{id}/report")
    @PreAuthorize("@ss.hasPerm('mes:dispatch:mine')")
    @OperLog(title = "生产任务-报工", type = OperType.INSERT) // i18n-ignore
    public R<Void> report(@PathVariable Long id, @Valid @RequestBody DispatchRequests.Report req) {
        dispatchService.report(id, req);
        return R.ok();
    }
}
