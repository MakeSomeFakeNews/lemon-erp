package com.lemon.erp.modules.scm.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.scm.model.OrderChangeStatus;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单变更单：审批中 → 已生效（订单升版本）/ 已驳回
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("scm_order_change")
public class ScmOrderChange extends BaseEntity {

    private String changeNo;

    private Long orderId;

    private Integer version;

    private String reason;

    /** APPROVING / APPROVED / REJECTED */
    private OrderChangeStatus status;

    private BigDecimal oldAmount;

    private BigDecimal newAmount;

    /** 变更前的整单优惠 */
    private BigDecimal oldWholeDiscount;

    /** 变更后的整单优惠：按变更后的明细重新分摊到未出入库的部分 */
    private BigDecimal newWholeDiscount;

    private String flowInstanceId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime approveTime;

    /** 1 为生效时已处理待补回余额（改了数量、单价的行并入未履约部分，其他行保留），0 为旧版生效的，升级脚本据此更正 */
    @JsonIgnore
    private Integer replenishTracked;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private Long createBy;

    @TableField(exist = false)
    private String orderNo;
    @TableField(exist = false)
    private String createByName;
    @TableField(exist = false)
    private List<ScmOrderChangeItem> items;
}
