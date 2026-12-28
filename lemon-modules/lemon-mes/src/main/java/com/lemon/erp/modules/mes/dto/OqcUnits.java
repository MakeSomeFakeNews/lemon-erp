package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.common.util.Decimals;
import com.lemon.erp.modules.mes.model.QcResult;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 一张已确认的出货检验单决定的产品数量。合格的检验单：送检数量 − 撤回的；不合格的检验单由处理单决定：
 * 让步接收、挑选合格的放行，待处置的冻结，报废、返工的已经不在拣出的产品中
 */
@Data
public class OqcUnits {

    private Long id;
    private Long materialId;
    private String batchNo;
    private QcResult result;
    private BigDecimal inspectQty;
    /** 合格的：之后判为不合格、处置时撤回的数量。不合格的：确认时已经在其他处理单中的数量，加上放行后又判为不合格的数量 */
    private BigDecimal revokedQty;
    /** 处理单中让步接收、挑选合格的数量 */
    private BigDecimal releasedQty;
    /** 处理单的数量 */
    private BigDecimal ncrQty;
    /** 处理单待处置的数量，已取消的为 0 */
    private BigDecimal pendingQty;
    /** 待处置的数量中，复检合格、由合格的检验单放行的数量 */
    private BigDecimal recheckedQty = BigDecimal.ZERO;

    public boolean failed() {
        return result == QcResult.FAIL;
    }

    /** 可以出库的数量 */
    public BigDecimal passed() {
        if (!failed()) {
            return inspectQty.subtract(Decimals.nz(revokedQty)).max(BigDecimal.ZERO);
        }
        BigDecimal elsewhere = inspectQty.subtract(ncrQty);
        return releasedQty.subtract(Decimals.nz(revokedQty).subtract(elsewhere).max(BigDecimal.ZERO)).max(BigDecimal.ZERO);
    }

    /** 不合格、没有放行的数量 */
    public BigDecimal rejected() {
        return failed() ? pendingQty.subtract(recheckedQty).max(BigDecimal.ZERO) : BigDecimal.ZERO;
    }

    /** 由这张检验单决定的拣出产品 */
    public BigDecimal live() {
        return passed().add(rejected());
    }
}
