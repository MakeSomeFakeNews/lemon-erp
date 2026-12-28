package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.OpOutsourceStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 工序委外单：把工单某道工序的在制品发给加工商加工（电镀、热处理等），收回后继续下道工序。
 * 在制品没有入库，收发不产生仓库单据；整件委外（有编码的物料）走委外采购订单（MesOutsourceMaterial）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_op_outsource")
public class MesOpOutsource extends BaseEntity {

    private String orderNo;

    private Long supplierId;

    private LocalDate orderDate;

    /** 要求收回日期 */
    private LocalDate dueDate;

    private OpOutsourceStatus status;

    private String flowInstanceId;

    private String remark;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long deptId;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String supplierName;
    @TableField(exist = false)
    private String createByName;
    /** 委外数量、含税加工费合计，在加工商处的数量（列表） */
    @TableField(exist = false)
    private BigDecimal totalQty;
    @TableField(exist = false)
    private BigDecimal totalAmount;
    @TableField(exist = false)
    private BigDecimal atSupplierQty;
    @TableField(exist = false)
    private Boolean overdue;
    @TableField(exist = false)
    private List<MesOpOutsourceItem> items;
    @TableField(exist = false)
    private List<MesOpOutsourceLog> logs;
}
