package com.lemon.erp.modules.mes.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.Disposition;
import com.lemon.erp.modules.mes.model.NcrSource;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.model.QcType;
import com.lemon.erp.modules.mes.model.WorkOrderStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 不合格品处理单（MRB）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("qms_ncr")
public class QmsNcr extends BaseEntity {

    private String ncrNo;

    private NcrSource source;

    private Long inspectionId;

    private Long materialId;

    private String batchNo;

    private BigDecimal qty;

    private Long supplierId;

    private Long woId;

    private String sourceNo;

    private String defectType;

    private String description;

    /** 主要处置方式（数量最多的一种），各种处置的数量见 lines */
    private Disposition disposition;

    /** 责任方(业务字典 qms_responsibility) */
    private String responsibility;

    private String reviewOpinion;

    private NcrStatus status;

    private String flowInstanceId;

    private String resultNote;

    private Long reworkWoId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime doneTime;

    /** 来源服务工单（客户投诉） */
    private Long ticketId;

    private String ticketNo;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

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
    @TableField(exist = false)
    private String woNo;
    @TableField(exist = false)
    private String inspNo;
    @TableField(exist = false)
    private String reworkWoNo;
    /** 来源检验单的检验类型 */
    @TableField(exist = false)
    private QcType inspType;
    @TableField(exist = false)
    private WorkOrderStatus woStatus;
    /** 来源检验单为工序委外收回检验时的收回记录 */
    @TableField(exist = false)
    private Long outsourceLogId;
    /** 出货检验待挑选时可逐件指定的序列号 */
    @TableField(exist = false)
    private List<String> sortSerials;
    /** 处置明细 */
    @TableField(exist = false)
    private List<QmsNcrLine> lines;
    /** 待处置数量 = 不合格数量 − 已处置完的数量 */
    @TableField(exist = false)
    private BigDecimal pendingQty;
    @TableField(exist = false)
    private String createByName;
}
