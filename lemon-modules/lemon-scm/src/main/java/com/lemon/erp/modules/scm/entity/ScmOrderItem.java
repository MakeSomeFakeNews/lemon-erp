package com.lemon.erp.modules.scm.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.util.Decimals;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_order_item")
public class ScmOrderItem extends BaseEntity {

    private Long orderId;

    private Long materialId;

    private BigDecimal qty;

    /** 含税单价 */
    private BigDecimal price;

    /** 税率（%） */
    private BigDecimal taxRate;

    /** 价税合计 */
    private BigDecimal amount;

    private BigDecimal taxAmount;

    /** 已入库 / 已出库数量 */
    private BigDecimal doneQty;

    /** 已退货数量 */
    private BigDecimal returnQty;

    /** 退货后需要补发（补收）的数量：退货时选择「补发」的计入，订单恢复相应的未完成数量 */
    private BigDecimal replenishQty;

    /** 其中尚未补回的数量。补回后为 0，{@link #replenishQty} 是累计值 */
    private BigDecimal replenishOpenQty;

    /** 尚未补回部分退货时冲减的金额、整单优惠分摊（订单币种），补回时按原数恢复。升级前退货的无法确定，为空 */
    private BigDecimal replenishOpenAmount;

    private BigDecimal replenishOpenShare;

    /**
     * 已出入库金额（订单币种）：出入库累加、退货补发时扣减。订单行最后一次出入库取 订单行金额 − 已出入库金额，
     * 保证累计金额精确等于订单行金额（整单优惠分摊后行金额不一定等于 数量 × 单价）
     */
    private BigDecimal doneAmount;

    /** 最近一次重新计价时已履约的数量和金额。未履约部分单独分配，不能从舍入后的新单价倒推历史 */
    private BigDecimal pricingBaseQty;

    private BigDecimal pricingBaseAmount;

    /** 最近一次重新计价时该订单最后一张出入库单，区分之前、之后的履约。空为没有重新计价，或升级前改价的 */
    @JsonIgnore
    private Long pricingBaseDocId;

    /** 已退款的退货金额（订单币种，退货选择退款、不补发的部分） */
    private BigDecimal returnAmount;

    /** 分摊到本行的整单优惠（含税），行金额已扣除；订单变更时据此还原优惠前单价并重新分摊 */
    private BigDecimal discountShare;

    /** 已出入库部分已分摊的整单优惠：每批按 剩余分摊额 × 本次数量 / 未完成数量 计入，最后一批取剩余；补发的退货按比例退回 */
    private BigDecimal doneShare;

    /** 退款不补发已冲回的合同优惠（订单币种），不恢复订单的可履约数量和优惠 */
    private BigDecimal returnShare;

    /** 存量退款优惠无法从正式单据可靠还原时，保留原数并暂停该行后续结算。新建行由数据库默认为已核对。 */
    private Integer returnShareStatus;

    public void requireReturnShareVerified() {
        if (returnShareStatus != null && returnShareStatus != 1) {
            throw new BizException("scm.error.returnShareUnverified", String.valueOf(orderId), String.valueOf(getId()));
        }
    }

    /** 尚未履约部分的优惠前单价，供订单变更回显 */
    @TableField(exist = false)
    private BigDecimal openGrossPrice;

    /** 订单关闭时本行的尾差调整（订单币种，已计入已出入库金额） */
    private BigDecimal closeAdjust;

    /** 关单含税尾差（本位币），旧订单为空 */
    private BigDecimal closeAdjustBase;

    /** 尾差调整的不含税金额（本位币）：采购订单计入月末成本核算的采购金额 */
    private BigDecimal closeAdjustNet;

    private LocalDate deliveryDate;

    private String remark;

    /** 录入单位（辅助单位），为空表示基本单位 */
    private String unitName;

    /** 录入单位的换算率：1 录入单位 = unitRatio 基本单位 */
    private BigDecimal unitRatio;

    /** 原价（行折扣、促销、返利抵扣前的含税单价），没有优惠时为空 */
    private BigDecimal origPrice;

    /** 行折扣率（%，如 10 表示优惠 10%），没有行折扣时为空 */
    private BigDecimal discountRate;

    /** 行折扣额（含税，订单币种）：round2(数量 × 原价) − round2(数量 × 折后单价)，没有时为 0 */
    private BigDecimal discountAmount;

    /** 行重量（千克）= 数量 × 物料单位重量，保存时计算 */
    private BigDecimal weight;

    /** 折后单价：行折扣后、促销和整单优惠前（只在保存时计算，用于价格控制） */
    @TableField(exist = false)
    private BigDecimal netPrice;

    /** 应用的折扣促销 / 赠品来源的买赠促销 */
    private Long promotionId;

    /** 1 赠品 */
    private Integer gift;

    @TableField(exist = false)
    private String promotionName;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    @TableField(exist = false)
    private String unit;

    @TableField(exist = false)
    private Integer batchEnabled;

    @TableField(exist = false)
    private Integer serialEnabled;

    /** 物料是否虚拟商品（服务项目，1 是）：出库不扣库存、不预留、不能发货通知 */
    @TableField(exist = false)
    private Integer isVirtual;

    public boolean isVirtualGoods() {
        return Integer.valueOf(1).equals(isVirtual);
    }

    /** 实际完成数量 = 已入库 / 已出库 - 已退货（可退货的上限） */
    public BigDecimal netQty() {
        return doneQty.subtract(returnQty);
    }

    /** 未完成数量 = 订购数量 - 已入库 / 已出库 + 需要补发的退货数量，不小于 0；退款的退货不再补发 */
    public BigDecimal remainingQty() {
        BigDecimal remaining = qty.subtract(doneQty).add(Decimals.nz(replenishQty));
        return remaining.signum() < 0 ? BigDecimal.ZERO : remaining;
    }
}
