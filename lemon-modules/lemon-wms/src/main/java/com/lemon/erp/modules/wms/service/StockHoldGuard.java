package com.lemon.erp.modules.wms.service;

import com.lemon.erp.modules.wms.entity.WmsStockHold;

/** 手工放行冻结库存前的校验，由冻结库存的业务模块实现 */
public interface StockHoldGuard {

    /** 冻结仍由业务单据处置、不能手工放行时抛出异常 */
    void checkManualRelease(WmsStockHold hold);
}
