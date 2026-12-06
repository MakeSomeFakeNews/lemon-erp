package com.lemon.erp.modules.fin.service;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.fin.model.AccountRole;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.company.CompanyProfileProvider;
import com.lemon.erp.modules.fin.entity.FinVoucher;
import com.lemon.erp.modules.fin.mapper.FinVoucherEntryMapper;
import com.lemon.erp.modules.fin.mapper.FinVoucherMapper;
import com.lemon.erp.modules.fin.model.VoucherLine;
import com.lemon.erp.modules.fin.model.VoucherSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.lemon.erp.modules.fin.model.FinConstants.toYearMonth;

/**
 * 增值税月末结转与附加税计提：
 * <ul>
 *   <li>一般纳税人：销项税额与进项税额相抵，差额转入未交增值税（进项大于销项时留抵）</li>
 *   <li>小规模纳税人：销售时已记入应交增值税（小规模纳税人），不结转；本期应纳税额为本期应收单凭证在该科目上的贷方净额</li>
 * </ul>
 * 按一般纳税人的未交增值税与小规模纳税人本期应纳税额之和计提城市维护建设税、教育费附加、地方教育附加（借 税金及附加）。
 * 两部分分别按科目余额 / 发生额计算，不按当前的纳税人类型，年度中途变更纳税人类型的期间也能正确结转
 */
@Service
@RequiredArgsConstructor
public class FinTaxService {


    private final FinVoucherService voucherService;
    private final FinVoucherMapper voucherMapper;
    private final FinVoucherEntryMapper entryMapper;
    private final FinAccountService accountService;
    private final FinAccountRuleService accountRules;
    private final FinPeriodService periodService;
    private final CompanyProfileProvider companyProfile;

    /**
     * @param output   销项税额余额
     * @param input    进项税额余额
     * @param payable  本期应交（未交增值税），留抵时为 0
     * @param surcharge 附加税合计
     * @param smallVat  小规模纳税人本期应纳增值税
     */
    public record VatResult(Long voucherId, BigDecimal output, BigDecimal input, BigDecimal payable, BigDecimal surcharge, BigDecimal smallVat) {
    }

    /** 本期是否已结转增值税 */
    public boolean transferred(int period) {
        return voucherMapper.exists(Wrappers.<FinVoucher>lambdaQuery().eq(FinVoucher::getSourceType, VoucherSource.TAX)
                .eq(FinVoucher::getSourceNo, sourceNo(period)));
    }

    /**
     * 生成增值税结转凭证（未审核），每期一次；删除凭证后可重新结转
     *
     * @param cityRate  城市维护建设税税率（%），默认 7
     * @param eduRate   教育费附加费率（%），默认 3
     * @param localRate 地方教育附加费率（%），默认 2
     */
    @Transactional
    public VatResult transfer(int period, BigDecimal cityRate, BigDecimal eduRate, BigDecimal localRate) {
        periodService.checkOpen(period);
        if (transferred(period)) {
            throw new BizException("fin.error.vatPeriodHasAlreadyTransferredDelete", period);
        }
        Long inputId = accountRules.accountId(AccountRole.INPUT_VAT);
        Long outputId = accountRules.accountId(AccountRole.OUTPUT_VAT);
        BigDecimal input = entryMapper.sumBalanceUpTo(inputId, period);
        BigDecimal output = entryMapper.sumBalanceUpTo(outputId, period).negate();
        BigDecimal smallVat = smallVat(period).max(BigDecimal.ZERO);
        if (output.signum() <= 0 && smallVat.signum() == 0) {
            if (input.signum() > 0) {
                throw new BizException("fin.error.noOutputVatInputVatCarried", period, input.toPlainString());
            }
            throw new BizException("fin.error.noOutputVat", period);
        }
        LocalDate date = toYearMonth(period).atEndOfMonth();
        String summary = "结转 " + period + " 增值税"; // i18n-ignore
        BigDecimal payable = BigDecimal.ZERO;
        List<VoucherLine> lines = new ArrayList<>();
        if (output.signum() > 0) {
            BigDecimal offset = input.signum() > 0 ? input.min(output) : BigDecimal.ZERO;
            payable = output.subtract(offset);
            lines.add(VoucherLine.debit(summary, outputId, null, output));
            lines.add(VoucherLine.credit(summary, inputId, null, offset));
            if (payable.signum() > 0) {
                lines.add(VoucherLine.credit(summary, accountRules.accountId(AccountRole.UNPAID_VAT), null, payable));
            }
        }
        BigDecimal base = payable.add(smallVat);
        BigDecimal surcharge = BigDecimal.ZERO;
        if (base.signum() > 0) {
            String s2 = "计提 " + period + " 附加税费"; // i18n-ignore
            BigDecimal city = tax(base, cityRate, 7);
            BigDecimal edu = tax(base, eduRate, 3);
            BigDecimal local = tax(base, localRate, 2);
            surcharge = city.add(edu).add(local);
            if (surcharge.signum() > 0) {
                lines.add(VoucherLine.debit(s2, accountRules.accountId(AccountRole.TAX_SURCHARGE), null, surcharge));
                lines.add(VoucherLine.credit(s2, accountRules.accountId(AccountRole.CITY_TAX), null, city));
                lines.add(VoucherLine.credit(s2, accountRules.accountId(AccountRole.EDU_SURCHARGE), null, edu));
                lines.add(VoucherLine.credit(s2, accountRules.accountId(AccountRole.LOCAL_EDU_SURCHARGE), null, local));
            }
        }
        if (lines.isEmpty()) {
            // 只有小规模纳税人的增值税且附加税费率都为 0
            throw new BizException("fin.error.vatNothingToTransfer", period);
        }
        Long voucherId = voucherService.createGenerated(date, VoucherSource.TAX, sourceNo(period), lines);
        return new VatResult(voucherId, output, input, payable, surcharge, smallVat);
    }

    /**
     * 小规模纳税人本期应纳增值税：本期应收单生成的凭证在应交增值税（小规模纳税人）科目上的贷方净额（退货为红字，缴纳税款不在其中）。
     * 一般纳税人没有该科目时为 0
     */
    BigDecimal smallVat(int period) {
        Long accountId;
        try {
            accountId = accountRules.accountId(AccountRole.SMALL_VAT);
        } catch (BizException e) {
            if (companyProfile.smallScale()) {
                throw e;
            }
            return BigDecimal.ZERO;
        }
        return entryMapper.sumPeriodCreditBySource(accountId, period, VoucherSource.AR);
    }

    private static BigDecimal tax(BigDecimal base, BigDecimal rate, int defaultRate) {
        BigDecimal r = rate == null ? BigDecimal.valueOf(defaultRate) : rate;
        if (r.signum() < 0 || r.compareTo(Decimals.HUNDRED) > 0) {
            throw new BizException("fin.error.taxRateMustBetween");
        }
        return base.multiply(r).divide(Decimals.HUNDRED, Decimals.MONEY_SCALE, Decimals.ROUNDING);
    }

    static String sourceNo(int period) {
        return "VAT-" + period;
    }
}
