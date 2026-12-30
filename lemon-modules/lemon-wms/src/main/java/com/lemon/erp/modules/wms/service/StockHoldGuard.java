package com.lemon.erp.modules.wms.service;

import com.lemon.erp.modules.wms.entity.WmsStockHold;
import com.lemon.erp.modules.wms.model.StockChange;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** 由冻结库存的业务模块校验放行及实物扣减 */
public interface StockHoldGuard {

    /** 冻结仍由业务单据处置、不能手工放行时抛出异常 */
    void checkManualRelease(WmsStockHold hold);

    /** 已合格、让步接收或已结案，不再需要重新冻结的来料检验单。 */
    default List<String> closedInspections(List<String> inspectionNos) {
        return List.of();
    }

    /** 按检验单号返回已执行且有放行数量的处置备注，用于识别旧版系统放行。 */
    default Map<String, Set<String>> dispositionRemarks(List<String> inspectionNos) {
        return Map.of();
    }

    /** 序列号库存扣减前，在同一事务中锁定并核对本次实际发出的实物 */
    default void checkSerialOutbound(List<StockChange> outgoing) {
    }
}
