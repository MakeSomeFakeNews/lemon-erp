package com.lemon.erp.framework.quality;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 出货检验：由质量管理实现，供应链的发货通知在拣货、出库、取消时调用（同一事务）。
 * 只处理设置了「出货需检验」的物料，其他物料不受影响
 */
public interface ShipmentInspection {

    /** 确认拣货后：按物料和批次生成出货检验任务，重新拣货时按新的数量调整还没有检验的任务 */
    void onPicked(String deliveryNo, Collection<Lot> lots);

    /** 发货通知取消：删除还没有检验的任务 */
    void onCancelled(String deliveryNo);

    /** 出库前：检验合格（含让步接收、挑选合格）的数量不足拣货数量时抛出业务异常 */
    void checkShip(String deliveryNo, Collection<Lot> lots);

    /** 不经过发货通知直接销售出库：包含需要出货检验的物料时抛出业务异常 */
    void checkDirect(Collection<Long> materialIds);

    /** 发货通知的出货检验情况 */
    List<Result> results(String deliveryNo);

    /** @param batchNo 批次号，没有批次为空串 */
    record Lot(Long materialId, String batchNo, BigDecimal qty) {
    }

    /**
     * @param status 检验单状态（InspectionStatus 的名称）
     * @param result 检验结论（QcResult 的名称），待检为空
     */
    record Result(Long inspectionId, String inspNo, Long materialId, String batchNo, BigDecimal qty, String status, String result) {
    }
}
