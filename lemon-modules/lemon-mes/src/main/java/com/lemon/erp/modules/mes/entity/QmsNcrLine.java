package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import com.lemon.erp.modules.mes.model.Disposition;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 不合格品处置明细：一张处理单可以按数量拆成多种处置；挑选出的不合格部分重新评审时追加新的明细
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("qms_ncr_line")
public class QmsNcrLine extends BaseEntity {

    private Long ncrId;

    private Disposition disposition;

    private BigDecimal qty;

    /** 返工方式：1 在原工单内返工（产品还没有入库） 0 生成返工工单（领出已入库的产品） */
    private Integer reworkInPlace;

    /** 返工工单的完工入库仓库 */
    private Long reworkWarehouseId;

    private Long reworkWoId;

    /** 挑选出的合格数量，其余重新评审 */
    private BigDecimal goodQty;

    /** 来料待挑选时属于本行的冻结数量，录入结果时放行不超过它。空为升级前评审的，或不是来料 */
    private BigDecimal heldQty;

    /** 1 已执行；0 审批中、已拒绝，或挑选还没有录入结果 */
    private Integer executed;

    private String resultNote;

    @TableField(exist = false)
    private String reworkWarehouseName;
    @TableField(exist = false)
    private String reworkWoNo;

    public boolean done() {
        return Integer.valueOf(1).equals(executed);
    }

    /** 已处置完的数量：挑选只算合格部分（没有记录挑选结果的历史数据算全部） */
    public BigDecimal settledQty() {
        if (!done()) {
            return BigDecimal.ZERO;
        }
        return disposition == Disposition.SORT && goodQty != null ? goodQty : qty;
    }
}
