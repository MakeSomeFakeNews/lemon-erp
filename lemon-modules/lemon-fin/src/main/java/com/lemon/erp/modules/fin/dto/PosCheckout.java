package com.lemon.erp.modules.fin.dto;

import com.lemon.erp.modules.scm.dto.TradeDocRequest;
import com.lemon.erp.modules.scm.entity.ScmTradeDoc;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public record PosCheckout(@NotBlank @Pattern(regexp = "[a-zA-Z0-9-]{16,64}") String checkoutKey,
                          @NotNull @Valid TradeDocRequest sale,
                          @NotEmpty @Size(max = 10) List<@Valid @NotNull Payment> payments) {

    public record Payment(@NotNull Long accountId, @NotBlank @Size(max = 16) String method,
                          @NotNull @DecimalMin("0.01") @Digits(integer = 16, fraction = 2) BigDecimal amount) {}

    public record Link(int lineNo, Long settlementId) {}

    public record Receipt(String settleNo, String method, BigDecimal amount) {}

    public record Ticket(ScmTradeDoc sale, List<Receipt> payments) {}
}
