package com.lemon.erp.modules.mes.dto;

import com.lemon.erp.modules.mes.model.OpOutsourceStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 工序委外的请求
 */
public final class OpOutsourceRequests {

    private OpOutsourceRequests() {
    }

    public record Save(
            @NotNull(message = "{mes.valid.selectProcessor}") Long supplierId,
            @NotNull(message = "{mes.valid.selectOrderDate}") LocalDate orderDate,
            LocalDate dueDate,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark,
            @NotEmpty(message = "{mes.valid.addOutsourceOps}") @Size(max = 200) List<@Valid @NotNull Item> items) {
    }

    /**
     * @param price   含税加工单价
     * @param taxRate 税率（%），为空取默认税率
     */
    public record Item(
            @NotNull(message = "{mes.valid.selectOperation}") Long opId,
            @NotNull(message = "{mes.valid.enterQuantity}") @DecimalMin(value = "0", inclusive = false, message = "{mes.valid.quantityMustGreater}")
            @Digits(integer = 14, fraction = 4) BigDecimal qty,
            @NotNull(message = "{mes.valid.enterOutsourcePrice}") @DecimalMin(value = "0", message = "{mes.valid.enterOutsourcePrice}")
            @Digits(integer = 14, fraction = 4) BigDecimal price,
            @DecimalMin("0") @DecimalMax("100") BigDecimal taxRate,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark) {
    }

    /** 发出 / 收回 */
    public record Move(
            @NotNull(message = "{mes.valid.selectBizDate}") LocalDate bizDate,
            @Size(max = 255, message = "{mes.valid.remarkCannotExceedCharacters}") String remark,
            @NotEmpty(message = "{mes.valid.enterMoveQty}") @Size(max = 200) List<@Valid @NotNull MoveItem> items) {
    }

    /**
     * @param qty         发出数量；收回时为合格数量（工序设置了收回检验的为送检数量）
     * @param scrapQty    收回：加工报废
     * @param returnedQty 收回：未加工退回
     */
    public record MoveItem(
            @NotNull Long itemId,
            @DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal qty,
            @DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal scrapQty,
            @DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal returnedQty) {
    }

    public record Query(OpOutsourceStatus status, Long supplierId, String keyword, Boolean overdue) {
    }
}
