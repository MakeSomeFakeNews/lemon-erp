package com.lemon.erp.modules.mes.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 质量检验：来料检验（IQC，来源采购入库）、过程检验（IPQC）、成品检验（FQC）、首件检验（FAI，来源生产工单）。
 * 有检验方案时按方案抽样、逐项记录结果（QmsInspectionItem）并自动判定。新增 / 修改使用 InspectionRequest
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_inspection")
public class MesInspection extends BaseEntity {

    private String inspNo;

    /** 录入、改量和撤销草稿绑定时递增，防止旧页面覆盖更新后的结论 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long revision;

    /** 本版由不支持版本号的旧接口录入；新版保存及系统撤销立即结束兼容。 */
    @JsonIgnore
    private Integer legacyEntry;

    private QcType type;

    private String sourceNo;

    private Long supplierId;

    private Long woId;

    /** 工单工序（首件检验、工序委外收回检验） */
    private Long woOpId;

    /** 工序委外的收回记录：确认后处理委外的待检数量 */
    private Long outsourceLogId;

    private Long planId;

    /** 上次送检时绑定的方案规则版本 */
    private Long planRevision;

    /** AQL 抽样的样本量字码 */
    private String sampleCode;

    /** 允收不良数 Ac */
    private Integer acceptQty;

    /** 拒收不良数 Re */
    private Integer rejectQty;

    private Long materialId;

    private String batchNo;

    /** 出货检验：录入时该批次各库位的拣货数量（第一行，库位:数量，逗号分隔）和序列号（之后每行一个库位和序列号）。与现在的拣货不一致的，检验的已经不是现在拣出的产品 */
    @JsonIgnore
    private String pickSnapshot;

    /** 出货检验：录入时确定的实际送检序列号，按序排列，每行一个。旧草稿没有此字段，须重新录入 */
    @JsonIgnore
    private String inspectSerials;

    private BigDecimal inspectQty;

    /** 不再由这张检验单决定的数量：成品检验对应的报工已撤销、已重新检验的，出货检验改由其他检验单、评审决定的 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private BigDecimal revokedQty;

    /** 出货检验不合格、但没有冻结的数量：库存已被其他单据占用，或确认时已不在拣货中，须核对库存并重新拣货 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private BigDecimal unfrozenQty;

    private BigDecimal sampleQty;

    private BigDecimal defectQty;

    private QcResult result;

    private String defectType;

    private String defectDesc;

    private LocalDate inspectDate;

    private String remark;

    private InspectionStatus status;

    private Long confirmBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime confirmTime;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    @TableField(exist = false)
    private String supplierName;

    @TableField(exist = false)
    private String woNo;

    @TableField(exist = false)
    private String createByName;

    @TableField(exist = false)
    private String planName;

    @TableField(exist = false)
    private String opName;

    /** 逐项检验结果（详情） */
    @TableField(exist = false)
    private List<QmsInspectionItem> items;

    /** 判定可以完工入库的数量（成品检验） */
    @JsonIgnore
    @TableField(exist = false)
    private BigDecimal passedQty;

    /** 不良明细（详情） */
    @TableField(exist = false)
    private List<QmsInspectionDefect> defects;
}
