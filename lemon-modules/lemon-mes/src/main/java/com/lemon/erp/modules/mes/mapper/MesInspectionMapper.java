package com.lemon.erp.modules.mes.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.lemon.erp.modules.mes.dto.InspectionQuery;
import com.lemon.erp.modules.mes.dto.QualitySummary;
import com.lemon.erp.modules.mes.entity.MesInspection;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface MesInspectionMapper extends BaseMapper<MesInspection> {

    IPage<MesInspection> selectPageList(IPage<MesInspection> page, @Param("q") InspectionQuery query);

    /** 按检验类型汇总 */
    List<QualitySummary> selectSummaryByType(@Param("beginDate") LocalDate beginDate, @Param("endDate") LocalDate endDate);

    /** 来料检验按供应商汇总 */
    List<QualitySummary> selectSummaryBySupplier(@Param("beginDate") LocalDate beginDate, @Param("endDate") LocalDate endDate);

    /**
     * 已确认的来料检验按供应商统计
     *
     * @return [{supplierId, batches, passBatches}]
     */
    List<Map<String, Object>> selectIqcStats(@Param("supplierIds") Collection<Long> supplierIds,
                                             @Param("beginDate") LocalDate beginDate, @Param("endDate") LocalDate endDate);

    /** 已锁定来料冻结，按入库单、物料、批次同步剩余任务 */
    List<MesInspection> selectOpenIqc(@Param("sourceNo") String sourceNo, @Param("materialId") Long materialId,
                                      @Param("batchNo") String batchNo);

    /** 已锁定发货通知。审批事务也须按最新草稿和待检任务核算 */
    List<MesInspection> selectOpenOqc(@Param("deliveryNo") String deliveryNo);

    /** 判退时撤销本单旧放行。报废或返工时同时检查未绑定实物的待检任务和判退草稿 */
    List<MesInspection> selectOqcForms(@Param("materialId") Long materialId, @Param("deliveries") Collection<String> deliveries,
                                       @Param("withdraw") boolean withdraw, @Param("quantity") boolean quantity);

    /** 锁定并读取最新的记录，只含本表字段；涉及工单的先锁定工单 */
    MesInspection selectForUpdate(@Param("id") Long id);
}
