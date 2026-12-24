package com.lemon.erp.modules.fin.controller;

import com.lemon.erp.modules.fin.model.BillStatus;
import com.lemon.erp.modules.fin.model.BillKind;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.data.SortParam;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import com.lemon.erp.modules.fin.dto.AgingRow;
import com.lemon.erp.modules.fin.dto.BillQuery;
import com.lemon.erp.modules.fin.dto.BillRequest;
import com.lemon.erp.modules.fin.dto.BillVoucherPreview;
import com.lemon.erp.modules.fin.entity.FinBill;
import com.lemon.erp.modules.fin.service.FinBillService;
import com.lemon.erp.modules.fin.service.FinPartnerLedgerService;
import com.lemon.erp.modules.fin.dto.PartnerSummaryRow;

/**
 * 应收单 /fin/bill/ar、应付单 /fin/bill/ap，权限标识按路径区分，如 fin:ar:list
 */
@RestController
@RequestMapping("/fin/bill/{kind:ar|ap}")
@RequiredArgsConstructor
public class FinBillController {

    private final FinBillService billService;
    private final FinPartnerLedgerService partnerLedgerService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':list')")
    public R<PageResult<FinBill>> page(@PathVariable String kind,
                                       @RequestParam(defaultValue = "1") long current,
                                       @RequestParam(defaultValue = "10") long size,
                                       @RequestParam(required = false) Long partnerId,
                                       @RequestParam(required = false) BillStatus status,
                                       @RequestParam(required = false) String keyword,
                                       @RequestParam(required = false) Boolean overdue,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate beginDate,
                                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
                                       @RequestParam(defaultValue = "false") boolean withAp) {
        return R.ok(billService.page(current, size, new BillQuery(billKind(kind), partnerId, status, keyword, overdue, beginDate, endDate, withAp)));
    }

    /** 往来单位未核销的单据：收付款核销时选择 */
    @GetMapping("/unsettled")
    @PreAuthorize("@ss.hasAnyPerm('fin:' + #kind + ':list', 'fin:receipt:add', 'fin:payment:add')")
    public R<List<FinBill>> unsettled(@PathVariable String kind, @RequestParam Long partnerId) {
        return R.ok(billService.unsettled(billKind(kind), partnerId));
    }

    /** 从已签收的发运单打开新增收款单，只列本次发运关联的未结清应收。 */
    @GetMapping("/shipment/{shipmentId}")
    @PreAuthorize("#kind == 'ar' and @ss.hasPerm('scm:shipment:list') and @ss.hasPerm('fin:receipt:add')")
    public R<List<FinBill>> shipmentReceivables(@PathVariable String kind, @PathVariable Long shipmentId) {
        return R.ok(billService.shipmentReceivables(shipmentId));
    }

    /** 账龄分析；withAp 挂接应付（仅应收）：关联供应商的未付应付按到期日计入同一分段（负数） */
    @GetMapping("/aging")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':list')")
    public R<PageResult<AgingRow>> aging(@PathVariable String kind,
                                         @RequestParam(defaultValue = "1") long current,
                                         @RequestParam(defaultValue = "10") long size,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
                                         @RequestParam(defaultValue = "false") boolean withAp, SortParam sort) {
        return R.ok(billService.aging(current, size, billKind(kind), asOf, withAp, sort));
    }

    /** 往来汇总：一个往来单位一行（期初、单据余额、预收预付、坏账、净欠款），可按单位、负责人（客户）、是否有余额筛选 */
    @GetMapping("/summary")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':list')")
    public R<PageResult<PartnerSummaryRow>> summary(@PathVariable String kind,
                                                    @RequestParam(defaultValue = "1") long current,
                                                    @RequestParam(defaultValue = "10") long size,
                                                    @RequestParam(required = false) Long partnerId,
                                                    @RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) Long ownerId,
                                                    @RequestParam(defaultValue = "true") boolean onlyBalance,
                                                    @RequestParam(defaultValue = "false") boolean withAp, SortParam sort) {
        return R.ok(partnerLedgerService.summary(current, size,
                new PartnerSummaryRow.Query(billKind(kind), partnerId, keyword, ownerId, onlyBalance, withAp), sort));
    }

    /** 往来汇总的合计（筛选条件同上） */
    @GetMapping("/summary/total")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':list')")
    public R<PartnerSummaryRow> summaryTotal(@PathVariable String kind,
                                             @RequestParam(required = false) Long partnerId,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) Long ownerId,
                                             @RequestParam(defaultValue = "true") boolean onlyBalance,
                                             @RequestParam(defaultValue = "false") boolean withAp) {
        return R.ok(partnerLedgerService.summaryTotal(new PartnerSummaryRow.Query(billKind(kind), partnerId, keyword, ownerId, onlyBalance, withAp)));
    }

    /** 手工录入（期初余额等） */
    @PostMapping
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':add')")
    @OperLog(title = "应收应付", type = OperType.INSERT) // i18n-ignore
    public R<Long> create(@PathVariable String kind, @Valid @RequestBody BillRequest req) {
        if (billKind(kind) != req.kind()) {
            return R.fail(Messages.get("fin.text.documentKindDoesNotMatch"));
        }
        return R.ok(billService.create(req));
    }

    @DeleteMapping("/{ids}")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':remove')")
    @OperLog(title = "应收应付", type = OperType.DELETE) // i18n-ignore
    public R<Void> delete(@PathVariable String kind, @PathVariable List<Long> ids) {
        billService.delete(ids);
        return R.ok();
    }

    /** 只读预览，不占用凭证号。 */
    @GetMapping("/voucher/preview/{ids}")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':voucher')")
    public R<List<BillVoucherPreview>> preview(@PathVariable String kind, @PathVariable List<Long> ids) {
        return R.ok(billService.previewVouchers(billKind(kind), ids));
    }

    /** 生成凭证，返回生成的凭证数 */
    @PostMapping("/voucher/{ids}")
    @PreAuthorize("@ss.hasPerm('fin:' + #kind + ':voucher')")
    @OperLog(title = "应收应付-生成凭证", type = OperType.INSERT) // i18n-ignore
    public R<Integer> voucher(@PathVariable String kind, @PathVariable List<Long> ids) {
        return R.ok(billService.generateVouchers(billKind(kind), ids));
    }

    /** 路径中的种类 ar / ap */
    private static BillKind billKind(String kind) {
        return BillKind.valueOf(kind.toUpperCase(Locale.ROOT));
    }
}
