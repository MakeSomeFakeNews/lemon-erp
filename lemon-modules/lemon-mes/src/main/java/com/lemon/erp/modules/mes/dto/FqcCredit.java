package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.common.util.Decimals;
import lombok.Data;

import java.math.BigDecimal;

/** 一张已确认的成品检验单可用于完工入库的数量 */
@Data
public class FqcCredit {

    private Long id;

    private BigDecimal inspectQty;

    /** 对应的报工已撤销的数量 */
    private BigDecimal revokedQty;

    /** 判定可以入库的数量：合格、让步接收为送检数量，不合格的为评审让步接收、挑选合格的数量 */
    private BigDecimal passedQty;

    /** 可用于完工入库的数量，不超过扣除已撤销报工后剩下的送检数量 */
    public BigDecimal credit() {
        return passedQty.min(inspectQty.subtract(Decimals.nz(revokedQty))).max(BigDecimal.ZERO);
    }
}
