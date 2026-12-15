package com.lemon.erp.modules.scm.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.scm.model.DocIssueStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 单据备注：在任何状态的单据（或客户）上追加的备注，可关联到明细商品；标记了事项类型的是「待处理事项」，有状态和处理记录。
 * 只写本表，不改变单据的金额、数量、库存和审核状态，也不记录单据的变更历史、不触发重新审批
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_doc_note")
public class ScmDocNote extends BaseEntity {

    /** 业务类型（DocNoteTarget.code），如 scm_sales、scm_salesOut、scm_customer */
    private String bizType;

    private Long bizId;

    /** 单据号快照（客户为客户编码） */
    private String docNo;

    /** 客户（销售类单据、客户本身） */
    private Long customerId;

    /** 供应商（采购类单据） */
    private Long supplierId;

    /** 关联订单：订单本身、出入库单 / 发货通知的来源订单（暂缓发货按订单控制） */
    private Long orderId;

    /** 关联的明细行，为空表示整张单据 */
    private Long lineId;

    /** 关联的商品（明细行的物料） */
    private Long materialId;

    private String content;

    /** 事项类型（业务字典 scm_doc_issue_type），为空表示普通备注 */
    private String issueType;

    /** 事项状态，普通备注为空 */
    private DocIssueStatus status;

    /** 事项负责人 */
    private Long assigneeId;

    /** 完成 / 取消时间 */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime finishTime;

    /** 单据的制单部门：备注按单据的数据权限查看 */
    @JsonIgnore
    private Long docDeptId;

    /** 单据的制单人（数据权限） */
    @JsonIgnore
    private Long docUserId;

    /** 登记人 */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String createByName;

    @TableField(exist = false)
    private String assigneeName;

    @TableField(exist = false)
    private String materialCode;

    @TableField(exist = false)
    private String materialName;

    @TableField(exist = false)
    private String spec;

    /** 客户 / 供应商名称 */
    @TableField(exist = false)
    private String partnerName;

    /** 往来对账单中对应的单据号（备注所在单据，或出入库单的来源订单上的备注对应到出入库单） */
    @TableField(exist = false)
    private String refNo;

    /** 当前用户能否修改、删除（本人登记的普通备注或待处理的事项） */
    @TableField(exist = false)
    private boolean editable;
}
