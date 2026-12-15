package com.lemon.erp.modules.scm.controller;

import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.ActionRequest;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.IssueQuery;
import com.lemon.erp.modules.scm.dto.DocNoteRequests.NoteRequest;
import com.lemon.erp.modules.scm.entity.ScmDocNote;
import com.lemon.erp.modules.scm.entity.ScmDocNoteLog;
import com.lemon.erp.modules.scm.model.HoldShipmentControl;
import com.lemon.erp.modules.scm.service.ScmDocNoteService;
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
import java.util.Map;

/**
 * 单据备注与待处理事项：查看权限与所在单据相同（在服务中校验），追加备注 scm:docNote:add，处理事项 scm:docIssue:handle，
 * 待处理事项列表 scm:docIssue:list
 */
@RestController
@RequestMapping("/scm")
@RequiredArgsConstructor
public class ScmDocNoteController {

    private final ScmDocNoteService noteService;

    /** 单据（或客户）上的备注 */
    @GetMapping("/doc-note")
    public R<List<ScmDocNote>> list(@RequestParam String bizType, @RequestParam Long bizId) {
        return R.ok(noteService.list(bizType, bizId));
    }

    @GetMapping("/doc-note/{id}")
    public R<ScmDocNote> detail(@PathVariable Long id) {
        return R.ok(noteService.detail(id));
    }

    /** 事项的处理记录 */
    @GetMapping("/doc-note/{id}/logs")
    public R<List<ScmDocNoteLog>> logs(@PathVariable Long id) {
        return R.ok(noteService.logs(id));
    }

    /** @return 新备注 ID */
    @PostMapping("/doc-note")
    @PreAuthorize("@ss.hasPerm('scm:docNote:add')")
    @OperLog(title = "单据备注-追加", type = OperType.INSERT) // i18n-ignore 操作日志存库
    public R<Long> create(@RequestParam String bizType, @RequestParam Long bizId, @Valid @RequestBody NoteRequest req) {
        return R.ok(noteService.create(bizType, bizId, req));
    }

    @PutMapping("/doc-note/{id}")
    @PreAuthorize("@ss.hasPerm('scm:docNote:add')")
    @OperLog(title = "单据备注-修改", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> update(@PathVariable Long id, @Valid @RequestBody NoteRequest req) {
        noteService.update(id, req);
        return R.ok();
    }

    @DeleteMapping("/doc-note/{id}")
    @PreAuthorize("@ss.hasPerm('scm:docNote:add')")
    @OperLog(title = "单据备注-删除", type = OperType.DELETE) // i18n-ignore 操作日志存库
    public R<Void> delete(@PathVariable Long id) {
        noteService.delete(id);
        return R.ok();
    }

    @PostMapping("/doc-note/{id}/assign")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:handle')")
    @OperLog(title = "待处理事项-指派", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> assign(@PathVariable Long id, @Valid @RequestBody ActionRequest req) {
        noteService.assign(id, req);
        return R.ok();
    }

    @PostMapping("/doc-note/{id}/process")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:handle')")
    @OperLog(title = "待处理事项-处理", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> process(@PathVariable Long id, @Valid @RequestBody ActionRequest req) {
        noteService.process(id, req);
        return R.ok();
    }

    @PostMapping("/doc-note/{id}/finish")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:handle')")
    @OperLog(title = "待处理事项-完成", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> finish(@PathVariable Long id, @Valid @RequestBody ActionRequest req) {
        noteService.finish(id, req);
        return R.ok();
    }

    @PostMapping("/doc-note/{id}/cancel")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:handle')")
    @OperLog(title = "待处理事项-取消", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> cancel(@PathVariable Long id, @Valid @RequestBody ActionRequest req) {
        noteService.cancel(id, req);
        return R.ok();
    }

    @PostMapping("/doc-note/{id}/reopen")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:handle')")
    @OperLog(title = "待处理事项-重新打开", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> reopen(@PathVariable Long id, @Valid @RequestBody ActionRequest req) {
        noteService.reopen(id, req);
        return R.ok();
    }

    /** 待处理事项列表（也用于客户资料中的「待处理事项」） */
    @GetMapping("/doc-issue")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:list')")
    public R<PageResult<ScmDocNote>> page(@RequestParam(defaultValue = "1") long current,
                                          @RequestParam(defaultValue = "10") long size,
                                          IssueQuery query) {
        return R.ok(noteService.page(current, size, query));
    }

    /**
     * 往来对账单中出入库单相关的备注和事项，按出入库单号分组（body 为单据号列表）
     *
     * @param customer true 客户，false 供应商
     */
    @PostMapping("/doc-issue/trade-docs")
    @PreAuthorize("@ss.hasPerm('scm:docIssue:list')")
    public R<Map<String, List<ScmDocNote>>> tradeDocs(@RequestParam boolean customer, @RequestParam Long partnerId,
                                                      @RequestBody List<String> docNos) {
        return R.ok(noteService.forTradeDocs(customer, partnerId, docNos));
    }

    /**
     * 销售出库前的暂缓发货提示：客户（及订单）上未完成的暂缓发货事项和控制方式，不控制时为空
     */
    @GetMapping("/doc-issue/holds")
    @PreAuthorize("@ss.hasAnyPerm('scm:salesOut:add', 'scm:salesOut:post', 'scm:delivery:list', 'scm:sales:list')")
    public R<Holds> holds(@RequestParam Long customerId, @RequestParam(required = false) Long orderId) {
        HoldShipmentControl control = noteService.holdControl();
        return R.ok(new Holds(control, control == HoldShipmentControl.NONE ? List.of() : noteService.holds(customerId, orderId)));
    }

    /**
     * @param control 控制方式
     * @param items   未完成的暂缓发货事项
     */
    public record Holds(HoldShipmentControl control, List<ScmDocNote> items) {
    }
}
