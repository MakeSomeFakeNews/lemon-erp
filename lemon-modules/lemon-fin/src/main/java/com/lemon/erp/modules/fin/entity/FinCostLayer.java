package com.lemon.erp.modules.fin.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 先进先出的期末结存批次，作为下一期核算的期初批次
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fin_cost_layer")
public class FinCostLayer extends BaseEntity {

    private Integer period;

    private Long materialId;

    /** 批次顺序，越小入库越早 */
    private Integer seq;

    private LocalDate inDate;

    private BigDecimal qty;

    private BigDecimal amount;

    /** 来源的完工工单，0 为采购等其他来源；空为升级前结转、没有记录来源 */
    private Long woId;

    /** 来源的采购订单，采购退货优先冲减 */
    private Long orderId;

    /** 来源的采购订单行，同一订单有价格不同的多行时按行匹配 */
    private Long orderItemId;
}
