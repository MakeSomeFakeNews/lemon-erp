package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 出货检验的实物台账：某个库存位置的一部分拣出产品的检验状态，每件产品只在一行中，没有记录的是还没有检验的。
 * <ul>
 *     <li>只有 inspectionId：由这张检验单（合格，或处理单让步接收、挑选合格）放行</li>
 *     <li>只有 ncrInspectionId：在这张检验单的处理单中待处置，库存冻结</li>
 *     <li>两者都有：待处置的产品复检合格，可以出库，库存仍由原处理单冻结</li>
 * </ul>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_oqc_lot")
public class MesOqcLot extends BaseEntity {

    private String deliveryNo;

    private Long warehouseId;

    /** 库位，0 为未指定 */
    private Long locationId;

    private Long materialId;

    /** 批次号，未启用批次管理为空串 */
    private String batchNo;

    /** 序列号，序列号管理的每件一行；未启用为空串 */
    private String serialNo;

    /** 放行的检验单 */
    private Long inspectionId;

    /** 待处置的处理单来源的检验单 */
    private Long ncrInspectionId;

    private BigDecimal qty;
}
