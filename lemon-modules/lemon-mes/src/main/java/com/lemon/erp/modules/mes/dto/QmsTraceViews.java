package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.InspectionStatus;
import com.lemon.erp.modules.mes.model.NcrStatus;
import com.lemon.erp.modules.mes.model.QcResult;
import com.lemon.erp.modules.mes.model.QcType;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 批次追溯
 */
public final class QmsTraceViews {

    private QmsTraceViews() {
    }

    /** 一个批次：物料 + 批次号 */
    public record BatchKey(Long materialId, String batchNo) {
    }

    /**
     * @param backward    反向：生产该批次领用的物料批次，逐层向下
     * @param forward     正向：领用该批次生产的产品批次，逐层向上
     * @param purchases   该批次及反向各批次的采购入库（供应商）
     * @param sales       该批次及正向各批次的销售出库、退货（客户）
     * @param inspections 该批次的检验单，含生产工单的首件、过程、成品检验
     * @param ncrs        该批次的不合格品处理单
     * @param truncated   批次过多，只展开了一部分
     */
    public record Trace(Node batch, List<Node> backward, List<Node> forward, List<Trade> purchases, List<Trade> sales,
                        List<Inspection> inspections, List<Ncr> ncrs, boolean truncated) {
    }

    /** 批次节点；同一批次多次出现时只在第一次出现处展开（repeated） */
    @Data
    public static class Node {
        private Integer id;
        /** 上级节点，直接上级为所查批次时为空 */
        private Integer parentId;
        private Long woId;
        private String woNo;
        private Long materialId;
        private String materialCode;
        private String materialName;
        private String unit;
        /** 没有启用批次管理的物料、还没有完工入库的工单为空串 */
        private String batchNo;
        /** 反向为净领用数量，正向为完工入库数量 */
        private BigDecimal qty;
        /** 当前在库数量 */
        private BigDecimal stockQty;
        private boolean repeated;
        /** 查询用：上级批次 */
        private Long keyMaterialId;
        private String keyBatchNo;
    }

    @Data
    public static class Trade {
        private Long docId;
        private String docNo;
        private String kind;
        private LocalDate bizDate;
        private Long partnerId;
        private String partnerName;
        private Long materialId;
        private String materialCode;
        private String materialName;
        private String unit;
        private String batchNo;
        /** 退货为负数 */
        private BigDecimal qty;
    }

    @Data
    public static class Inspection {
        private Long id;
        private String inspNo;
        private QcType type;
        private String sourceNo;
        private BigDecimal inspectQty;
        private QcResult result;
        private InspectionStatus status;
        private LocalDate inspectDate;
    }

    @Data
    public static class Ncr {
        private Long id;
        private String ncrNo;
        private BigDecimal qty;
        private String description;
        private NcrStatus status;
    }
}
