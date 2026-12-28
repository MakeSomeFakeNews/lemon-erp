package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.model.QcResult;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 一张已确认的出货检验单决定的产品数量 */
@Data
public class OqcUnits {

    private Long id;
    private Long materialId;
    private String batchNo;
    private QcResult result;
    private BigDecimal inspectQty;
    /** 改由其他检验单、评审决定的数量 */
    private BigDecimal revokedQty;
    private LocalDateTime confirmTime;
    /** 不合格品处置中让步接收、挑选合格的数量 */
    private BigDecimal releasedQty;
    /** 不合格品处置中报废、返工的数量，已经不在拣出的产品中 */
    private BigDecimal removedQty;

    public boolean failed() {
        return result == QcResult.FAIL;
    }

    /** 仍由这张检验单决定的数量 */
    public BigDecimal live() {
        return inspectQty.subtract(Decimals.nz(revokedQty)).subtract(removedQty).max(BigDecimal.ZERO);
    }

    /** 可以出库的数量 */
    public BigDecimal passed() {
        return failed() ? releasedQty.min(live()) : live();
    }

    /** 不合格、还没有放行的数量 */
    public BigDecimal rejected() {
        return live().subtract(passed());
    }
}
