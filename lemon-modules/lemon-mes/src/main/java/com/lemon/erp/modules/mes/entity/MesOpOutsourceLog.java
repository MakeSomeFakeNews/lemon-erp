package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.OpOutsourceMove;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 工序委外收发记录：一次发出 / 收回的每道工序一行，同一次的单号相同
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_op_outsource_log")
public class MesOpOutsourceLog extends BaseEntity {

    private String docNo;

    private Long orderId;

    private Long itemId;

    private OpOutsourceMove kind;

    private LocalDate bizDate;

    /** 发出数量 / 收回数量（合格 + 报废 + 未加工退回 + 待检） */
    private BigDecimal qty;

    private BigDecimal goodQty;

    private BigDecimal scrapQty;

    private BigDecimal returnedQty;

    private BigDecimal checkingQty;

    /** 收回后的检验单（工序设置了收回检验） */
    private Long inspectionId;

    private String remark;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String woNo;
    @TableField(exist = false)
    private Integer opSeq;
    @TableField(exist = false)
    private String opName;
    @TableField(exist = false)
    private String inspNo;
    /** 已生成应付的含税加工费 */
    @TableField(exist = false)
    private BigDecimal amount;
    @TableField(exist = false)
    private String createByName;
}
