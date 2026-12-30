package com.lemon.erp.modules.fin.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 工单各物料截至期末的净领料和在产品余额，以后期间退料按实际金额冲减
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fin_wo_material_cost")
public class FinWoMaterialCost extends BaseEntity {

    private Integer period;

    private Long woId;

    private Long materialId;

    /** 累计净领料数量 */
    private BigDecimal issuedQty;

    /** 累计净领料金额 */
    private BigDecimal issuedAmount;

    /** 仍在在产品中的数量，按完工比例扣除已转出的 */
    private BigDecimal wipQty;

    /** 仍在在产品中的金额 */
    private BigDecimal wipAmount;
}
