package com.lemon.erp.modules.scm.controller;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.framework.security.PermissionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.lemon.erp.modules.scm.dto.TradeDocQuery;
import com.lemon.erp.modules.scm.dto.TradeDocRequest;
import com.lemon.erp.modules.scm.dto.TradePreviewRequest;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import com.lemon.erp.modules.scm.model.TradeKind;
import com.lemon.erp.modules.scm.service.ScmTradeDocService;
import com.lemon.erp.modules.scm.service.ScmTradeDraftService;

import java.util.List;

/**
 * 采购入库 /scm/purchaseIn、采购退货 /scm/purchaseReturn、销售出库 /scm/salesOut、销售退货 /scm/salesReturn：
 * 共用一套接口，权限标识按路径区分，如 scm:purchaseIn:add。保存即审核（出入库），没有修改、删除；
 * 业务参数 scm.tradeDoc.draft 开启时可先存草稿（{@link ScmTradeDraftController}），此时直接保存即审核还需要审核权限 scm:{kind}:post。
 * 创建发运单的用户（scm:shipment:add）只能查看销售出库单
 */
@RestController
@RequestMapping("/scm/{kind:purchaseIn|purchaseReturn|salesOut|salesReturn}")
@RequiredArgsConstructor
public class ScmTradeDocController {

    private final ScmTradeDocService docService;
    private final ScmTradeDraftService draftService;
    private final PermissionService permissionService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('scm:' + #kind + ':list') or (#kind == 'salesOut' and @ss.hasPerm('scm:shipment:add'))")
    public R<PageResult<ScmTradeDoc>> page(@PathVariable String kind,
                                           @RequestParam(defaultValue = "1") long current,
                                           @RequestParam(defaultValue = "10") long size,
                                           TradeDocQuery query, SortParam sort) {
        return R.ok(docService.page(TradeKind.ofPath(kind), current, size, query, sort));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('scm:' + #kind + ':list') or (#kind == 'salesOut' and @ss.hasPerm('scm:shipment:add'))")
    public R<ScmTradeDoc> detail(@PathVariable String kind, @PathVariable Long id) {
        return R.ok(docService.detail(TradeKind.ofPath(kind), id));
    }

    /** 引用订单的金额预览，退货和补收补发均按已执行的金额余额计算 */
    @PostMapping("/preview")
    @PreAuthorize("@ss.hasPerm('scm:' + #kind + ':add') or @ss.hasPerm('scm:' + #kind + ':post')")
    public R<List<ScmTradeDocService.Quote>> preview(@PathVariable String kind, @Valid @RequestBody TradePreviewRequest req) {
        return R.ok(docService.preview(TradeKind.ofPath(kind), req));
    }

    /** @return 新单据 ID */
    @PostMapping
    @PreAuthorize("@ss.hasPerm('scm:' + #kind + ':add')")
    @OperLog(title = "采购销售出入库", type = OperType.INSERT) // i18n-ignore
    public R<Long> create(@PathVariable String kind, @Valid @RequestBody TradeDocRequest req) {
        TradeKind tradeKind = TradeKind.ofPath(kind);
        // 启用草稿时「保存并审核」需要审核权限；未启用时保存即审核，只需新增权限（与原来一致）
        if (draftService.enabled() && !permissionService.hasPerm("scm:" + kind + ":post")) {
            throw new BizException("scm.error.noPermissionPostTrade", Messages.get(tradeKind.getLabelKey()));
        }
        return R.ok(docService.create(tradeKind, req));
    }
}
