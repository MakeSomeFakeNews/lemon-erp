package com.lemon.erp.modules.scm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_trade_doc_item")
public class ScmTradeDocItem extends BaseEntity {

    private Long docId;

    private Long orderItemId;

    private Long materialId;

    /** 本行的仓库（仅销售出库可选），为空表示表头仓库 */
    private Long warehouseId;

    /** 库位，0 为未指定 */
    private Long locationId;

    private String batchNo;

    private LocalDate productionDate;

    private LocalDate expiryDate;

    private BigDecimal qty;

    /** 含税单价（取订单） */
    private BigDecimal price;

    private BigDecimal taxRate;

    private BigDecimal amount;

    /** 成交净额和本行实际分摊优惠（订单币种）。历史明细可能为空 */
    private BigDecimal amountFc;

    private BigDecimal discountShareFc;

    private BigDecimal taxAmount;

    /** 优惠前含税单价（整单优惠分摊前，本位币）：明细、打印、价格记忆、价格参考都用它；历史单据为空，同单价 */
    private BigDecimal grossPrice;

    /** 本行分摊的整单优惠（本位币，含税）：优惠前金额 = 价税合计 + 本项 */
    private BigDecimal discountShare;

    /** 行折扣前的含税单价（本位币），没有行折扣时为空 */
    private BigDecimal origPrice;

    /** 行折扣率（%），取订单明细 */
    private BigDecimal discountRate;

    /** 本行实际分摊的行折扣额（本位币，含税） */
    private BigDecimal discountAmount;

    /** 本行实际分摊的行折扣额（订单币种） */
    private BigDecimal lineDiscountFc;

    /** 重量（千克）= 数量 × 物料单位重量 */
    private BigDecimal weight;

    /** 本行分摊的采购运费（本位币），计入存货成本 */
    private BigDecimal freightShare;

    /** 序列号，逗号分隔 */
    private String serialNos;

    private String remark;

    /** 1 买赠的赠品（订单明细 gift） */
    @TableField(exist = false)
    private Integer gift;

    /** 物料是否虚拟商品（服务项目，1 是）：没有库存流水，出库成本为 0 */
    @TableField(exist = false)
    private Integer isVirtual;

    /** 批次登记的生产日期、有效期（销售出库等随批次带出显示） */
    @TableField(exist = false)
    private LocalDate batchProductionDate;

    @TableField(exist = false)
    private LocalDate batchExpiryDate;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    @TableField(exist = false)
    private String unit;

    @TableField(exist = false)
    private String locationCode;

    /** 实际仓库的名称（明细仓库，为空时为表头仓库） */
    @TableField(exist = false)
    private String warehouseName;
}
