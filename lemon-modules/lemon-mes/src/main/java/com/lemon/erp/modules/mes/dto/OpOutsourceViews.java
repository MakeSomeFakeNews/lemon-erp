package com.lemon.erp.modules.mes.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 工序委外的查询结果
 */
public final class OpOutsourceViews {

    private OpOutsourceViews() {
    }

    /** 可以委外的工序：已下达、生产中工单还没有做完、没有安排委外的数量 */
    @Data
    public static class Candidate {
        private Long opId;
        private Long woId;
        private String woNo;
        private Integer opSeq;
        private String opName;
        private String materialCode;
        private String materialName;
        private String spec;
        private String unit;
        /** 工艺路线设置为委外 */
        private Integer outsource;
        private Long supplierId;
        private String supplierName;
        private BigDecimal price;
        private Integer outsourceDays;
        private LocalDate planEnd;
        /** 还可以安排委外的数量 */
        private BigDecimal qty;
        /** 其中上道工序已完成、现在可以发出的数量 */
        private BigDecimal readyQty;
        @JsonIgnore
        private BigDecimal woQty;
        /** 未完成的委外单已安排、还没有收回的数量 */
        @JsonIgnore
        private BigDecimal orderedQty;
    }

    /** 加工商在制：已发出还没有收回的数量 */
    @Data
    public static class AtSupplier {
        private Long itemId;
        private Long orderId;
        private String orderNo;
        private Long supplierId;
        private String supplierName;
        private LocalDate dueDate;
        private String woNo;
        private Integer opSeq;
        private String opName;
        private String materialCode;
        private String materialName;
        private String unit;
        private BigDecimal atSupplierQty;
        private BigDecimal checkingQty;
        private LocalDate lastSendDate;
        private Boolean overdue;
    }
}
