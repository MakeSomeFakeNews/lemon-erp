package com.lemon.erp.modules.scm.model;

import java.time.LocalDate;

/**
 * 客户执行价的有效状态（字典 scm_price_validity），按开始 / 结束日期与当天比较得出，不存库
 */
public enum PriceValidity {
    /** 未生效：开始日期在今天之后 */
    PENDING,
    /** 生效中 */
    ACTIVE,
    /** 已过期：结束日期在今天之前 */
    EXPIRED;

    /** @param begin 开始日期，为空表示不限
     *  @param end   结束日期（含当天），为空表示长期有效 */
    public static PriceValidity of(LocalDate begin, LocalDate end, LocalDate today) {
        if (begin != null && begin.isAfter(today)) {
            return PENDING;
        }
        if (end != null && end.isBefore(today)) {
            return EXPIRED;
        }
        return ACTIVE;
    }

    /** 某天是否在有效期内（含开始、结束日期） */
    public static boolean covers(LocalDate begin, LocalDate end, LocalDate day) {
        return (begin == null || !begin.isAfter(day)) && (end == null || !end.isBefore(day));
    }
}
