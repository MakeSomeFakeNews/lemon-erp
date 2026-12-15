package com.lemon.erp.modules.fin.service;

import com.lemon.erp.framework.record.RecordType;
import com.lemon.erp.framework.record.RecordTypeProvider;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.workflow.ApproveStatus;
import com.lemon.erp.modules.fin.entity.FinAdvance;
import com.lemon.erp.modules.fin.entity.FinCustomerStatement;
import com.lemon.erp.modules.fin.entity.FinExpenseClaim;
import com.lemon.erp.modules.fin.entity.FinFundTransfer;
import com.lemon.erp.modules.fin.entity.FinIoDoc;
import com.lemon.erp.modules.fin.entity.FinLoan;
import com.lemon.erp.modules.fin.entity.FinSettlement;
import com.lemon.erp.modules.fin.entity.FinSupplierStatement;
import com.lemon.erp.modules.fin.mapper.FinAdvanceMapper;
import com.lemon.erp.modules.fin.mapper.FinCustomerStatementMapper;
import com.lemon.erp.modules.fin.mapper.FinExpenseClaimMapper;
import com.lemon.erp.modules.fin.mapper.FinFundTransferMapper;
import com.lemon.erp.modules.fin.mapper.FinInvoiceMapper;
import com.lemon.erp.modules.fin.mapper.FinIoDocMapper;
import com.lemon.erp.modules.fin.mapper.FinLoanMapper;
import com.lemon.erp.modules.fin.mapper.FinSettlementMapper;
import com.lemon.erp.modules.fin.mapper.FinSupplierStatementMapper;
import com.lemon.erp.modules.fin.mapper.FinVoucherMapper;
import com.lemon.erp.modules.fin.model.ExpenseClaimStatus;
import com.lemon.erp.modules.fin.model.IoStatus;
import com.lemon.erp.modules.fin.model.LoanStatus;
import com.lemon.erp.modules.fin.model.SettleKind;
import com.lemon.erp.modules.fin.model.StatementStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 财务业务记录类型（附件、变更历史）：凭证（原始凭证、发票扫描件）、供应商对账单（发票，财务与供应商门户共用）、
 * 客户对账单（签字盖章的扫描件，财务与经销商门户共用）、发票（版式文件），
 * 以及资金单据的凭证截图（issue #168）：费用报销（发票、车票、付款截图）、员工借款、收款单、付款单、预收预付、其他收支、账户调拨（转账回单）。
 * 资金单据提交、审核或确认后附件锁定：仍可追加（如出纳付款后补传银行回单），只能删除本人上传的
 */
@Component
@RequiredArgsConstructor
public class FinRecordTypes implements RecordTypeProvider {

    private final FinVoucherMapper voucherMapper;
    private final FinSupplierStatementMapper statementMapper;
    private final FinInvoiceMapper invoiceMapper;
    private final FinCustomerStatementMapper customerStatementMapper;
    private final FinExpenseClaimMapper claimMapper;
    private final FinLoanMapper loanMapper;
    private final FinSettlementMapper settlementMapper;
    private final FinAdvanceMapper advanceMapper;
    private final FinIoDocMapper ioDocMapper;
    private final FinFundTransferMapper transferMapper;

    @Override
    public List<RecordType> recordTypes() {
        return List.of(new RecordType("fin_voucher", "fin.label.voucher", "fin:voucher:list", "fin:voucher:edit",
                        null, voucherMapper::selectById),
                // 对账单的发票等附件：财务与供应商门户共用
                new RecordType("fin_statement", "fin.label.supplierStatement", "fin:statement:list,portal:statement:list",
                        "fin:statement:edit,portal:statement:confirm", null, this::statement),
                // 客户对账单（客户签字盖章的扫描件等）：财务与经销商门户共用
                new RecordType("fin_customer_statement", "fin.label.customerStatement", "fin:customerStatement:list,dealer:statement:list",
                        "fin:customerStatement:edit,dealer:statement:confirm", null, this::customerStatement),
                // 发票的版式文件（PDF / OFD）、XML
                new RecordType("fin_invoice", "fin.label.invoice", "fin:invoice:list", "fin:invoice:edit", null, invoiceMapper::selectById),
                // 资金单据：报销、借款的付款人（出纳）也可以上传（付款截图、银行回单）
                new RecordType("fin_claim", "fin.label.expenseClaim", "fin:claim:list", "fin:claim:add,fin:claim:pay",
                        null, claimMapper::selectById)
                        .lockAttachmentsWhen(FinExpenseClaim.class, c -> c.getStatus() != ExpenseClaimStatus.DRAFT),
                new RecordType("fin_loan", "fin.label.employeeLoan", "fin:loan:list", "fin:loan:add,fin:loan:pay",
                        null, loanMapper::selectById)
                        .lockAttachmentsWhen(FinLoan.class, l -> l.getStatus() != LoanStatus.DRAFT),
                new RecordType("fin_receipt", "fin.label.receipt", "fin:receipt:list", "fin:receipt:add,fin:receipt:confirm",
                        null, id -> settlement(id, SettleKind.RECEIPT))
                        .lockAttachmentsWhen(FinSettlement.class, FinRecordTypes::settlementLocked),
                new RecordType("fin_payment", "fin.label.payment", "fin:payment:list", "fin:payment:add,fin:payment:confirm",
                        null, id -> settlement(id, SettleKind.PAYMENT))
                        .lockAttachmentsWhen(FinSettlement.class, FinRecordTypes::settlementLocked),
                // 预收预付、账户调拨保存即生效（生成凭证）
                new RecordType("fin_advance", "fin.label.advanceReceiptPayment", "fin:advance:list", "fin:advance:add",
                        null, advanceMapper::selectById)
                        .lockAttachmentsWhen(FinAdvance.class, a -> true),
                new RecordType("fin_io", "fin.label.ioDoc", "fin:io:list", "fin:io:add,fin:io:edit,fin:io:confirm",
                        null, ioDocMapper::selectById)
                        .lockAttachmentsWhen(FinIoDoc.class, d -> d.getStatus() != IoStatus.DRAFT),
                new RecordType("fin_transfer", "fin.label.fundTransfer", "fin:transfer:list", "fin:transfer:edit",
                        null, transferMapper::selectById)
                        .lockAttachmentsWhen(FinFundTransfer.class, t -> true));
    }

    /** 收款单、付款单共用一张表，按种类区分权限 */
    private FinSettlement settlement(long id, SettleKind kind) {
        FinSettlement s = settlementMapper.selectById(id);
        return s != null && s.getKind() == kind ? s : null;
    }

    /** 收付款单草稿、被驳回时可以修改，附件不锁定 */
    private static boolean settlementLocked(FinSettlement s) {
        return s.getStatus() != ApproveStatus.DRAFT && s.getStatus() != ApproveStatus.REJECTED;
    }

    /** 供应商账号只能访问本供应商已发送的对账单 */
    private FinSupplierStatement statement(long id) {
        FinSupplierStatement st = statementMapper.selectById(id);
        if (st == null) {
            return null;
        }
        Long supplierId = SecurityUtils.getLoginUser().supplierId();
        return supplierId == null || (supplierId.equals(st.getSupplierId()) && st.getStatus() != StatementStatus.DRAFT) ? st : null;
    }

    /** 经销商账号只能访问本客户已发送的客户对账单 */
    private FinCustomerStatement customerStatement(long id) {
        FinCustomerStatement st = customerStatementMapper.selectById(id);
        return FinCustomerStatementService.FLOW.visible(st, SecurityUtils.getLoginUser().customerId()) ? st : null;
    }
}
