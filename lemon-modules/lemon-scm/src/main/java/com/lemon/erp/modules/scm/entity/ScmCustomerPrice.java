package com.lemon.erp.modules.scm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lemon.erp.modules.scm.model.PriceValidity;

/**
 * 客户执行价：客户 × 物料的含税单价（基本单位、本位币），开单默认价最优先。
 * 可设置有效期（开始、结束日期，为空表示不限），同一客户同一物料可有多段不重叠的价格（可提前设置未来的价格），开单按单据日期匹配
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_customer_price")
public class ScmCustomerPrice extends BaseEntity {

    private Long customerId;

    private Long materialId;

    private BigDecimal price;

    /** 税率（%），为空时开单不改税率 */
    private BigDecimal taxRate;

    private String remark;

    /** 开始日期（含），为空表示不限 */
    private LocalDate beginDate;

    /** 结束日期（含），为空表示长期有效 */
    private LocalDate endDate;

    /** 有效状态（按今天计算，只用于显示） */
    @TableField(exist = false)
    private PriceValidity validity;

    /** 导出时填写 */
    @TableField(exist = false)
    private String customerCode;

    /** 导出时填写 */
    @TableField(exist = false)
    private String customerName;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    @TableField(exist = false)
    private String unit;
}
