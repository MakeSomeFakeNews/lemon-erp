package com.lemon.erp.modules.scm.dto;

import com.lemon.erp.modules.scm.model.FreightBearer;
import com.lemon.erp.modules.scm.model.FreightSettle;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;

import java.math.BigDecimal;

/** 发货通知出库仅补录本次运费，订单、仓库和出库明细均由服务端读取。 */
public record DeliveryShipRequest(
        @DecimalMin(value = "0", message = "{scm.valid.freightCannotLess}")
        @Digits(integer = 16, fraction = 2, message = "{scm.valid.freightDecimals}") BigDecimal freight,
        FreightBearer freightBearer,
        Long carrierSupplierId,
        FreightSettle freightSettle,
        Long freightAccountId) {

    public static final DeliveryShipRequest EMPTY = new DeliveryShipRequest(null, null, null, null, null);
}
