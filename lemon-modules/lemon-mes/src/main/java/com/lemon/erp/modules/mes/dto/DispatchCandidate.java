package com.lemon.erp.modules.mes.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 可以派工的工序：已下达、生产中的工单中还有未派数量的 */
@Data
public class DispatchCandidate {
    private Long woId;
    private Long opId;
    private String woNo;
    private String materialCode;
    private String materialName;
    private String spec;
    private String unit;
    private Integer opSeq;
    private String opName;
    private Long workCenterId;
    private String workCenterName;
    /** 工作中心的班次 ID，逗号分隔，不分班次为空 */
    private String shiftIds;
    /** 1 委外工序 */
    private Integer outsource;
    private BigDecimal woQty;
    /** 合格 + 报废 */
    private BigDecimal doneQty;
    /** 已派工还没有完成的数量 */
    private BigDecimal dispatchedQty;
    /** 可派数量 = 工单数量 − 前序工序报废 − 本工序已报工 − 正在委外 − 已派未完成 */
    private BigDecimal availableQty;
    private LocalDate planStart;
    private LocalDate planEnd;
}
