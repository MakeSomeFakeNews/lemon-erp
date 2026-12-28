package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 工序委外单明细：一张工单的一道工序一行。在加工商处 = 已发出 − 合格 − 报废 − 未加工退回 − 收回待检
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_op_outsource_item")
public class MesOpOutsourceItem extends BaseEntity {

    private Long orderId;

    private Long woId;

    private Long opId;

    /** 委外数量 */
    private BigDecimal qty;

    /** 含税加工单价（元 / 合格品） */
    private BigDecimal price;

    private BigDecimal taxRate;

    /** 累计发出 */
    private BigDecimal sentQty;

    /** 累计收回合格（需要检验的为检验合格、让步接收后的数量） */
    private BigDecimal goodQty;

    private BigDecimal scrapQty;

    /** 未加工退回，可以再次发出 */
    private BigDecimal returnedQty;

    /** 收回待检 */
    private BigDecimal checkingQty;

    private String remark;

    @TableField(exist = false)
    private String woNo;
    @TableField(exist = false)
    private Integer opSeq;
    @TableField(exist = false)
    private String opName;
    @TableField(exist = false)
    private Integer outsourceQc;
    @TableField(exist = false)
    private String materialCode;
    @TableField(exist = false)
    private String materialName;
    @TableField(exist = false)
    private String spec;
    @TableField(exist = false)
    private String unit;
    /** 上道工序已完成、现在可以发出的数量 */
    @TableField(exist = false)
    private BigDecimal sendableQty;

    public BigDecimal getAtSupplierQty() {
        return sentQty == null ? null : sentQty.subtract(goodQty).subtract(scrapQty).subtract(returnedQty).subtract(checkingQty);
    }

    /** 还没有发出的数量（未加工退回的可以再发） */
    public BigDecimal getUnsentQty() {
        return sentQty == null ? null : qty.subtract(sentQty).add(returnedQty);
    }
}
