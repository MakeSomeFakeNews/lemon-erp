package com.lemon.erp.modules.mes.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.modules.mes.model.WorkOrderSource;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import com.lemon.erp.modules.mes.model.WorkOrderType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 生产工单。只作为查询结果返回，新增 / 修改使用 WorkOrderRequest
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_work_order")
public class MesWorkOrder extends BaseEntity {

    private String woNo;

    private Long materialId;

    private Long cadSnapshotId;

    private Long bomId;

    private BigDecimal qty;

    /** NORMAL 普通 / REWORK 返工 */
    private WorkOrderType woType;

    private LocalDate planStart;

    private LocalDate planEnd;

    /** 默认完工入库仓库 */
    private Long warehouseId;

    /** WorkOrderStatus */
    private WorkOrderStatus status;

    private BigDecimal finishedQty;

    /**
     * 报工报废数量：各工序报工的报废数合计（每件只会在一道工序报废）。完工入库 + 报废达到工单数量时工单完工，
     * 在制产出（MRP、齐套、可承诺量）= 工单数量 − 完工 − 报废
     */
    private BigDecimal scrapQty;

    /** 工单来源 */
    private WorkOrderSource source;

    private Long planId;

    /** 来源工单：拆分自、返工自 */
    private Long sourceWoId;

    private String remark;

    private Long deptId;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime releaseTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime finishTime;

    /** 关闭时间：成本核算在关闭当期转出剩余在产品 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime closeTime;

    /**
     * 关闭时（或报工报废、改量后不经完工入库而完工时）尚未转入产品的成本（净领料成本 + 工费 − 已转入完工产品）。
     * 没有「查看成本金额」权限时不返回
     */
    private BigDecimal closeCost;

    /** 其中追加到已完工产品库存的部分，其余（没有完工、产品已出库）计入当期成本 */
    private BigDecimal closeStockCost;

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

    @TableField(exist = false)
    private String bomVersion;

    @TableField(exist = false)
    private String warehouseName;

    @TableField(exist = false)
    private String createByName;

    /** 用料，仅详情返回 */
    @TableField(exist = false)
    private List<MesWoMaterial> materials;

    /** 工序，仅详情返回 */
    @TableField(exist = false)
    private List<MesWoOp> ops;
}
