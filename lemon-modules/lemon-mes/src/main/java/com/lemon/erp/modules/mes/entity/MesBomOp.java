package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_bom_op")
public class MesBomOp extends BaseEntity {

    private Long bomId;

    /** 工序号 */
    private Integer seq;

    private String name;

    private Long workCenterId;

    /** 标准工时（小时 / 个） */
    private BigDecimal stdHours;

    /** 计件单价（元 / 合格品） */
    private BigDecimal pieceRate;

    /** 首件检验：须首件检验合格后才能继续报工（1 是） */
    private Integer firstArticle;

    private String remark;

    /** 委外工序：1 发给加工商加工（工序委外），产能排程按加工天数，不占用工作中心 */
    private Integer outsource;

    /** 默认加工商 */
    private Long outsourceSupplierId;

    /** 默认含税加工单价（元 / 合格品） */
    private BigDecimal outsourcePrice;

    /** 加工天数（发出到收回） */
    private Integer outsourceDays;

    /** 收回检验：1 收回后先检验，合格才计入工序进度 */
    private Integer outsourceQc;

    @TableField(exist = false)
    private String workCenterName;

    @TableField(exist = false)
    private String outsourceSupplierName;
}
