package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.ItemMethod;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.math.BigDecimal;
import java.util.List;

/**
 * 检验项目结果
 *
 * @param planItemId  方案项目：有值时项目名称、判定方式、上下限以方案为准
 * @param measured    定量项目的实测值（不合格数按超出上下限的个数计算）
 * @param defectCount 定性项目的不合格样本数
 */
public record InspectionItemRequest(
        Long planItemId,
        @Size(max = 64, message = "{mes.valid.inspectionItemNameCannotExceedCharacters}") String name,
        ItemMethod method,
        @Size(max = 255) String standard,
        BigDecimal lowerLimit,
        BigDecimal upperLimit,
        @Size(max = 16) String unit,
        Boolean critical,
        @Size(max = MAX_MEASURED, message = "{mes.valid.mostMeasuredValues}") List<
                @Digits(integer = 12, fraction = 6, message = "{mes.valid.measuredPrecision}") BigDecimal> measured,
        @Min(value = 0, message = "{mes.valid.defectCountCannotLess}")
        @JsonDeserialize(using = InspectionCountDeserializer.class) Integer defectCount) {

    public InspectionItemRequest {
        // 可以有空值（未录入），只去掉多余的尾零
        measured = measured == null ? null : measured.stream().map(v -> v == null ? null : v.stripTrailingZeros()).toList();
    }

    /** 每个定量项目最多录入的实测值个数。逗号分隔保存，qms_inspection_item.measured 的长度须容纳全部合法的值 */
    public static final int MAX_MEASURED = 200;
}
