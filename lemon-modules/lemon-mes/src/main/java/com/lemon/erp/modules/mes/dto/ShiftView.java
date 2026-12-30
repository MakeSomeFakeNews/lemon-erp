package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.entity.MesShift;

import java.time.LocalDate;
import java.util.List;

/**
 * 报工时的班次
 *
 * @param shifts  工作中心的班次，不分班次时为空
 * @param shiftId 默认班次
 * @param date    默认报工日期：班次开始的日期，夜班过了零点仍为前一天
 */
public record ShiftView(List<MesShift> shifts, Long shiftId, LocalDate date) {
}
