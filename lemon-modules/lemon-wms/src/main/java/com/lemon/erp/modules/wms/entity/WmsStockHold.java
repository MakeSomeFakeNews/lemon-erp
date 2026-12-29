package com.lemon.erp.modules.wms.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.wms.model.HoldStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 库存冻结：来料待检、检验不合格的库存，冻结数量计入 wms_stock.frozen_qty，不能出库
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("wms_stock_hold")
public class WmsStockHold extends BaseEntity {

    private HoldStatus status;

    private Long warehouseId;

    private Long locationId;

    private Long materialId;

    private String batchNo;

    /** 冻结时的数量 */
    private BigDecimal holdQty;

    /** 仍冻结的数量（退货、放行后减少） */
    private BigDecimal qty;

    /** 来源：采购入库单号 */
    private String sourceNo;

    /** 采购订单 ID */
    private Long orderId;

    /** 供应商 ID */
    private Long partnerId;

    /** 检验单号 */
    private String inspNo;

    /** 仍冻结的序列号（来料，或与来料冻结重叠的出货判退），逗号分隔。空为非序列号物料，或旧数据、未区分实物的出货判退 */
    @JsonIgnore
    private String serialNos;

    /** 1 为同一实物已由来料冻结占用冻结数，本行不重复计入 wms_stock.frozen_qty，来料放行时转由本行占用 */
    @JsonIgnore
    private Integer covered;

    /** 解除待报废冻结的报废出库单，冲销该单时按此恢复冻结 */
    @JsonIgnore
    private Long scrapDocId;

    private String remark;

    /** 手工放行后还可以重新冻结的数量，重新冻结、采购退货后减少；检验合格、处理单处置的放行为 0。空为没有放行，或升级前放行的 */
    @JsonIgnore
    private BigDecimal releaseQty;

    private Long releaseBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime releaseTime;

    @TableField(exist = false)
    private String warehouseName;
    @TableField(exist = false)
    private String locationCode;
    @TableField(exist = false)
    private String materialCode;
    @TableField(exist = false)
    private String materialName;
    @TableField(exist = false)
    private String spec;
    @TableField(exist = false)
    private String unit;
    @TableField(exist = false)
    private String partnerName;
    @TableField(exist = false)
    private String releaseByName;
}
