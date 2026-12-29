package com.lemon.erp.modules.fin.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.framework.tenant.reset.TenantDataCleaner;
import com.lemon.erp.framework.tenant.reset.TenantResetContext;
import com.lemon.erp.framework.tenant.reset.TenantTable;
import com.lemon.erp.modules.fin.entity.FinCashAccount;
import com.lemon.erp.modules.fin.mapper.FinCashAccountMapper;
import com.lemon.erp.modules.fin.mapper.FinTenantDataMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * 账套初始化：财务模块。凭证、往来、资金、资产、成本、预算、会计期间以及各项期初（科目期初、期初未达账；
 * 期初库存、期初往来、存货期初分别是出入库单、应收应付单、成本核算记录）都是业务数据，一起清除，之后可按启用向导重新录入期初；
 * 会计科目、币种、收支类别、凭证科目设置、资金账户保留（资金账户的日记账期初、对账单期初清零）；
 * 汇率、标准成本、提成规则为基础资料
 */
@Component
@Order(60)
@RequiredArgsConstructor
public class FinTenantDataCleaner implements TenantDataCleaner {

    private static final String CASH_ACCOUNT_TABLE = "fin_cash_account";

    private final FinTenantDataMapper mapper;
    private final FinCashAccountMapper cashAccountMapper;

    @Override
    public List<TenantTable> tables() {
        return TenantTable.concat(
                TenantTable.business("fin_account_opening", "fin_period", "fin_voucher", "fin_voucher_entry", "fin_bill",
                        "fin_pos_payment", "fin_ledger_note", "fin_settlement", "fin_settlement_item", "fin_settlement_advance", "fin_offset", "fin_netting",
                        "fin_netting_item", "fin_io_doc", "fin_io_doc_item", "fin_invoice", "fin_invoice_item", "fin_invoice_line",
                        "fin_advance", "fin_advance_apply", "fin_supplier_statement", "fin_supplier_statement_line",
                        "fin_customer_statement", "fin_customer_statement_line", "fin_asset_move", "fin_asset_check",
                        "fin_asset_check_item", "fin_consumable_use", "fin_consumable_use_item", "fin_note", "fin_note_log",
                        "fin_fund_transfer", "fin_fund_plan_item", "fin_bank_statement", "fin_bank_opening_item",
                        "fin_expense_claim", "fin_expense_claim_item", "fin_loan", "fin_loan_repay", "fin_asset",
                        "fin_depreciation", "fin_cost_run", "fin_material_cost", "fin_cost_layer", "fin_wo_cost", "fin_wo_material_cost", "fin_budget",
                        "fin_commission", "fin_commission_line"),
                TenantTable.master("fin_exchange_rate", "fin_std_cost_version", "fin_std_cost", "fin_commission_rule"),
                TenantTable.keep("fin_book_control", "fin_account", "fin_currency", "fin_io_category", "fin_account_rule"),
                // 资金账户保留，期初金额清零（期初未达账已随业务数据删除）
                TenantTable.custom(CASH_ACCOUNT_TABLE));
    }

    @Override
    public void clean(TenantResetContext context) {
        context.deleteTables(this, mapper);
        // 按 ID 更新：只有「不等于」的条件会被防全表更新拦截（单租户模式没有租户条件）
        List<Long> ids = cashAccountMapper.selectList(Wrappers.<FinCashAccount>lambdaQuery()
                        .select(FinCashAccount::getId, FinCashAccount::getJournalOpening, FinCashAccount::getStatementOpening))
                .stream()
                .filter(c -> nonZero(c.getJournalOpening()) || nonZero(c.getStatementOpening()))
                .map(FinCashAccount::getId).toList();
        if (!ids.isEmpty()) {
            cashAccountMapper.update(Wrappers.<FinCashAccount>lambdaUpdate()
                    .set(FinCashAccount::getJournalOpening, BigDecimal.ZERO)
                    .set(FinCashAccount::getStatementOpening, BigDecimal.ZERO)
                    .in(FinCashAccount::getId, ids));
        }
    }

    private static boolean nonZero(BigDecimal v) {
        return v != null && v.signum() != 0;
    }
}
