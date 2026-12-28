package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.ItemMethod;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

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
        @Size(max = MAX_MEASURED, message = "{mes.valid.mostMeasuredValues}") List<BigDecimal> measured,
        @Min(value = 0, message = "{mes.valid.defectCountCannotLess}") Integer defectCount) {

    /** 每个定量项目最多录入的实测值个数 */
    public static final int MAX_MEASURED = 200;
}
