package com.lemon.erp.modules.mes.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/** 出货检验：复检合格的数量中，来自仍待处置的不合格品处理单的部分（库存仍由该处理单冻结） */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("mes_oqc_recheck")
public class MesOqcRecheck extends BaseEntity {

    private String deliveryNo;

    /** 复检合格的检验单 */
    private Long inspectionId;

    /** 原来判为不合格的检验单 */
    private Long sourceInspectionId;

    private BigDecimal qty;
}
