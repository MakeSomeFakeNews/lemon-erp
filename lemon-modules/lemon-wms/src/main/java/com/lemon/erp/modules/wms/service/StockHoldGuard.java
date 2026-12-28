package com.lemon.erp.modules.wms.service;

import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.model.StockChange;

import java.util.List;

/** 由冻结库存的业务模块校验放行及实物扣减 */
public interface StockHoldGuard {

    /** 冻结仍由业务单据处置、不能手工放行时抛出异常 */
    void checkManualRelease(WmsStockHold hold);

    /** 序列号库存扣减前，在同一事务中锁定并核对本次实际发出的实物 */
    default void checkSerialOutbound(List<StockChange> outgoing) {
    }
}
