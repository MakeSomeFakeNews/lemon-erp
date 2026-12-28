package com.lemon.erp.modules.mes.mapper;

import com.lemon.erp.modules.mes.dto.QmsTraceViews;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 批次追溯（只读，关联仓库、供应链的单据）
 */
public interface QmsTraceMapper {

    QmsTraceViews.Node selectBatch(@Param("materialId") Long materialId, @Param("batchNo") String batchNo);

    /** 生产各批次的工单净领用的物料批次 */
    List<QmsTraceViews.Node> selectComponents(@Param("keys") Collection<QmsTraceViews.BatchKey> keys);

    /** 净领用了各批次的工单（产品，不含数量和批次） */
    List<QmsTraceViews.Node> selectUsedBy(@Param("keys") Collection<QmsTraceViews.BatchKey> keys);

    /** 各工单完工入库的产品批次和数量 */
    List<QmsTraceViews.Node> selectOutputs(@Param("woIds") Collection<Long> woIds);

    /** 各批次的在库数量 */
    List<QmsTraceViews.Node> selectStock(@Param("keys") Collection<QmsTraceViews.BatchKey> keys);

    List<QmsTraceViews.Trade> selectPurchases(@Param("keys") Collection<QmsTraceViews.BatchKey> keys);

    List<QmsTraceViews.Trade> selectSales(@Param("keys") Collection<QmsTraceViews.BatchKey> keys);

    List<QmsTraceViews.Inspection> selectInspections(@Param("materialId") Long materialId, @Param("batchNo") String batchNo);

    List<QmsTraceViews.Ncr> selectNcrs(@Param("materialId") Long materialId, @Param("batchNo") String batchNo);
}
