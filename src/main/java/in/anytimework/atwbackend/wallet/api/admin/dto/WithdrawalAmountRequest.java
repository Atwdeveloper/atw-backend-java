package in.anytimework.atwbackend.wallet.api.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * The amount of a withdrawal ({@code POST /api/v1/admin/wallet/workers/{workerId}/withdrawals} and its
 * {@code /quote}). Only its shape is checked here (400); the wallet's rules (minimum, balance, charge) answer 422.
 */
public record WithdrawalAmountRequest(
        @Schema(description = "What leaves the worker's Available, in rupees with up to 2 decimals. A charge, if any, "
                + "is taken out of it: the bank receives the amount less the charge.", example = "1500.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount
) {
}
