package com.lemon.erp.modules.mes.entity;

import com.lemon.erp.modules.mes.model.MrpResultStatus;
import com.lemon.erp.modules.mes.model.SupplyType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * MRP 运算结果：每个物料每个时段一行（不分时段时一行），自制件建议生产、采购件建议采购
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_mrp_result")
public class MesMrpResult extends BaseEntity {

    private Long runId;

    private Long materialId;

    /** 低层码 */
    private Integer levelNo;

    /** SupplyType：MAKE / BUY / OUTSOURCE / PHANTOM */
    private SupplyType supplyType;

    private Long bomId;

    private BigDecimal grossQty;

    /** 期初可用：第一行为现有库存，之后各行为上一行的结余 */
    private BigDecimal onHandQty;

    /** 本时段需要之前能到货的在途 */
    private BigDecimal scheduledQty;

    /** 晚于需求到货、需要催交（或提前完工）的在途：抵扣净需求，不重复建议 */
    private BigDecimal lateQty;

    /** 其中最晚的预计到货日期 */
    private LocalDate lateDate;

    /** 需要催交的单号，逗号分隔 */
    private String lateDocs;

    private BigDecimal allocatedQty;

    private BigDecimal safetyQty;

    private BigDecimal netQty;

    private BigDecimal suggestQty;

    private LocalDate requiredDate;

    private LocalDate releaseDate;

    private Long supplierId;

    private BigDecimal price;

    /** 处理状态 */
    private MrpResultStatus status;

    private String releaseNo;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    @TableField(exist = false)
    private String unit;

    @TableField(exist = false)
    private String supplierName;
}
