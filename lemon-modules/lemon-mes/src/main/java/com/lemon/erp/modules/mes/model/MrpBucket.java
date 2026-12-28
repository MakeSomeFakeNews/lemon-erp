package com.lemon.erp.modules.mes.model;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/** MRP 的时段：同一物料按时段分别计算净需求 */
public enum MrpBucket {
    /** 不分时段：同一物料的需求合并，取最早的需求日期，在途不论何时到货都可用 */
    NONE,
    /** 按天 */
    DAY,
    /** 按周（周一至周日） */
    WEEK;

    /** 日期所在时段的第一天 */
    public LocalDate start(LocalDate date) {
        return this == WEEK ? date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) : date;
    }
}
