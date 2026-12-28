package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.entity.MesCheckItem;
import com.lemon.erp.modules.mes.model.CheckResult;
import com.lemon.erp.modules.mes.model.EquipmentStatus;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 设备点检的返回结构 */
public final class EquipmentCheckViews {

    private EquipmentCheckViews() {
    }

    /** 当天点检情况：设置了点检项目、没有报废的设备 */
    @Data
    public static class Today {
        private Long equipmentId;
        private String code;
        private String name;
        private String location;
        private Long workCenterId;
        private String workCenterName;
        private EquipmentStatus status;
        private Integer itemCount;
        /** 开始点检的日期：设置点检项目或第一次点检的日期，取较早的 */
        private LocalDate startDate;
        /** 当天最近一次点检，没有点检为空 */
        private Long checkId;
        private CheckResult result;
        private String checkByName;
        private LocalDateTime checkTime;
        /** 当天需要点检：运行中，且所属工作中心当天开工 */
        private Boolean required;
    }

    /** 点检表单：设备和点检项目 */
    public record Form(Long equipmentId, String code, String name, String location, EquipmentStatus status, List<MesCheckItem> items) {
    }

    /**
     * 月度点检表的一行
     *
     * @param days     日期（1 ~ 31）→ 结果，当天有一次异常即为异常
     * @param workDays 当月需要点检的日期（工作中心开工），未到的、开始点检之前的日期不含
     */
    public record MonthRow(Long equipmentId, String code, String name, String workCenterName, Map<Integer, CheckResult> days, List<Integer> workDays) {
    }

    /** 某设备某天的点检结果 */
    @Data
    public static class DayResult {
        private Long equipmentId;
        private LocalDate checkDate;
        private Integer abnormal;
    }
}
