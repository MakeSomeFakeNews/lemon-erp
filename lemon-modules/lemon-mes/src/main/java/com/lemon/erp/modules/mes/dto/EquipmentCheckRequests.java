package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.CheckMethod;
import com.lemon.erp.modules.mes.model.CheckResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** 设备点检的请求 */
public final class EquipmentCheckRequests {

    private EquipmentCheckRequests() {
    }

    /** 点检项目，整体替换；为空表示设备不需要点检 */
    public record Items(@NotNull @Size(max = 50, message = "{mes.valid.mostCheckItems}") List<@Valid @NotNull Item> items) {
    }

    public record Item(
            @NotBlank(message = "{mes.valid.enterCheckItemName}") @Size(max = 64, message = "{mes.valid.checkItemNameTooLong}") String name,
            @NotNull(message = "{mes.valid.selectCheckMethod}") CheckMethod method,
            @Size(max = 255, message = "{mes.valid.contentCannotExceedCharacters}") String standard,
            @Digits(integer = 12, fraction = 4) BigDecimal lowerLimit,
            @Digits(integer = 12, fraction = 4) BigDecimal upperLimit,
            @Size(max = 16) String unit) {
    }

    /** @param repair 有异常时报修（已有未完成的维修单时关联它） */
    public record Submit(
            @NotNull(message = "{mes.valid.selectEquipment}") Long equipmentId,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark,
            Boolean repair,
            @NotEmpty(message = "{mes.valid.completeCheckItems}") List<@Valid @NotNull Line> items) {
    }

    /** @param abnormal 判断项目：是否异常；数值项目按上下限判断，忽略 */
    public record Line(
            @NotNull Long itemId,
            Boolean abnormal,
            @Digits(integer = 12, fraction = 4) BigDecimal value,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark) {
    }

    public record Query(Long equipmentId, CheckResult result, String keyword, LocalDate begin, LocalDate end) {
    }
}
