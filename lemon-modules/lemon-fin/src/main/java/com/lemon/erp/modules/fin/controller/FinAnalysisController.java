package com.lemon.erp.modules.fin.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.modules.fin.dto.FinAnalysis;
import com.lemon.erp.modules.fin.model.AdjustMode;
import com.lemon.erp.modules.fin.model.BillKind;
import com.lemon.erp.modules.fin.service.FinAnalysisService;
import com.lemon.erp.modules.fin.service.FinPartnerLedgerService;
import com.lemon.erp.modules.fin.service.FinStockAgeService;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * 经营分析：毛利分析、往来对账单、库龄分析、存货对账、现金流量表
 */
@RestController
@RequestMapping("/fin")
@RequiredArgsConstructor
public class FinAnalysisController {

    private final FinAnalysisService analysisService;
    private final FinStockAgeService stockAgeService;
    private final FinPartnerLedgerService partnerLedgerService;

    @GetMapping("/analysis/gross-margin")
    @PreAuthorize("@ss.hasPerm('fin:analysis:list')")
    public R<FinAnalysis.GrossMargin> grossMargin(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate begin,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                                                  @RequestParam(defaultValue = "MATERIAL") String groupBy,
                                                  @RequestParam(required = false) Long customerId) {
        return R.ok(analysisService.grossMargin(begin, end, groupBy, customerId));
    }

    /**
     * 往来对账单：kind 为 AR（客户）/ AP（供应商）；withAp 挂接关联供应商的应付（仅客户）。
     * 传 size 时明细分页（每行余额基于之前的全部明细），不传时返回全部明细（打印、导出）
     */
    @GetMapping("/partner-statement")
    @PreAuthorize("@ss.hasPerm('fin:partnerStatement:list')")
    public R<FinAnalysis.PartnerStatement> partnerStatement(@RequestParam BillKind kind, @RequestParam Long partnerId,
                                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate begin,
                                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                                                            @RequestParam(defaultValue = "false") boolean withAp,
                                                            @RequestParam(required = false) Long current,
                                                            @RequestParam(required = false) Long size) {
        return R.ok(partnerLedgerService.statement(kind, partnerId, begin, end, withAp, current, size));
    }

    @PutMapping("/partner-statement/note")
    @PreAuthorize("@ss.hasPerm('fin:partnerStatement:list') and @ss.hasPerm('fin:partnerStatement:note')")
    @OperLog(title = "往来对账核对备注", type = OperType.UPDATE) // i18n-ignore
    public R<Void> saveLedgerNote(@Valid @RequestBody FinAnalysis.LedgerNote note) {
        partnerLedgerService.saveNote(note);
        return R.ok();
    }

    /** 销售毛利明细（按单据明细）；adjustMode 为调整项的显示方式，不传为汇总到底部 */
    @GetMapping("/analysis/gross-margin/detail")
    @PreAuthorize("@ss.hasPerm('fin:analysis:list')")
    public R<FinAnalysis.MarginDetail> grossMarginDetail(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate begin,
                                                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
                                                         @RequestParam(required = false) Long customerId,
                                                         @RequestParam(required = false) String keyword,
                                                         @RequestParam(required = false) AdjustMode adjustMode) {
        return R.ok(analysisService.grossMarginDetail(begin, end, customerId, keyword, adjustMode));
    }

    /** 库龄分析：buckets 为分段上限（天，逗号分隔，递增），为空用默认 30,60,90,180,365 */
    @GetMapping("/analysis/stock-age")
    @PreAuthorize("@ss.hasPerm('fin:analysis:list')")
    public R<FinAnalysis.StockAge> stockAge(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
                                            @RequestParam(required = false) Long warehouseId,
                                            @RequestParam(required = false) String category,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) List<Integer> buckets) {
        return R.ok(stockAgeService.analyze(asOf, warehouseId, category, keyword, buckets));
    }

    @GetMapping("/analysis/inventory")
    @PreAuthorize("@ss.hasPerm('fin:analysis:list')")
    public R<FinAnalysis.InventoryReconciliation> inventory(@RequestParam int period) {
        return R.ok(analysisService.inventoryReconciliation(period));
    }

    @GetMapping("/report/cash-flow")
    @PreAuthorize("@ss.hasAnyPerm('fin:report:list', 'fin:analysis:list')")
    public R<FinAnalysis.CashFlow> cashFlow(@RequestParam int begin, @RequestParam int end) {
        return R.ok(analysisService.cashFlow(begin, end));
    }
}
