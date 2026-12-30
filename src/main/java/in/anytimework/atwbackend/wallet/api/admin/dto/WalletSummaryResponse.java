package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.wallet.application.WalletSummaryView;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One worker's wallet ({@code GET /api/v1/admin/wallet/workers/{workerId}}). Every amount is in rupees with 2
 * decimals. Available = released − onTheWay − withdrawn.
 */
public record WalletSummaryResponse(
        UUID workerId,
        @Schema(description = "What can be withdrawn now: released − onTheWay − withdrawn. Below 0 when payroll "
                + "lowered the worker's pay after a withdrawal; then no withdrawal can be requested.",
                example = "2350.50")
        BigDecimal available,
        @Schema(description = "Pay credited to the worker (payroll's Released), each payroll month rounded as its pay "
                + "slip is.", example = "5350.50")
        BigDecimal released,
        @Schema(description = "Salary pay waiting for its month's release or the worker's exit. Not withdrawable yet.",
                example = "1200.00")
        BigDecimal pending,
        @Schema(description = "Unpaid trial pay, paid if the trial passes. Not withdrawable yet.", example = "0.00")
        BigDecimal trialPay,
        @Schema(description = "The amounts of the withdrawals asked for or being processed.", example = "1000.00")
        BigDecimal onTheWay,
        @Schema(description = "The amounts of the paid withdrawals, charges included.", example = "2000.00")
        BigDecimal withdrawn,
        @Schema(description = "True when available is below 0.") boolean belowZero,
        @Schema(nullable = true, description = "The worker's withdrawal that is asked for or being processed; left out "
                + "when there is none. A worker has at most one at a time.")
        OpenWithdrawal openWithdrawal,
        @Schema(description = "This India month's withdrawals and the settings in force today.") ThisMonth thisMonth,
        @Schema(description = "The worker's bank account, without its number.") BankAccount bankAccount,
        @Schema(description = "When these figures were read.") Instant asOf
) {

    public static WalletSummaryResponse from(WalletSummaryView v) {
        WalletSummaryView.OpenWithdrawal open = v.openWithdrawal();
        return new WalletSummaryResponse(v.workerId(), v.available(), v.released(), v.pending(), v.trialPay(),
                v.onTheWay(), v.withdrawn(), v.belowZero(),
                open == null ? null : new OpenWithdrawal(open.id(), open.referenceNumber(), open.status(),
                        open.amount(), open.requestedAt(), open.version()),
                new ThisMonth(v.thisMonth().freePerMonth(), v.thisMonth().countedThisMonth(),
                        v.thisMonth().freeLeft(), v.thisMonth().extraCharge(), v.thisMonth().minimumAmount()),
                new BankAccount(v.bankAccount().hasBankAccount(), v.bankAccount().verified(),
                        v.bankAccount().accountLast4()),
                v.asOf());
    }

    @Schema(description = "The worker's open withdrawal.")
    public record OpenWithdrawal(
            UUID id,
            @Schema(example = "WDR0000012") String referenceNumber,
            @Schema(description = "REQUESTED or PROCESSING.") WithdrawalStatus status,
            @Schema(example = "1000.00") BigDecimal amount,
            Instant requestedAt,
            @Schema(description = "Send it back with the next action on this withdrawal.") long version
    ) {
    }

    @Schema(description = "This India month's withdrawals and the settings in force today.")
    public record ThisMonth(
            @Schema(description = "The free withdrawals a month allows.", example = "4") int freePerMonth,
            @Schema(description = "The withdrawals asked for this month that are not failed, returned, rejected or "
                    + "cancelled.", example = "1")
            int countedThisMonth,
            @Schema(description = "The free withdrawals left this month; never below 0.", example = "3") int freeLeft,
            @Schema(description = "The charge for each withdrawal after the free ones.", example = "10.00")
            BigDecimal extraCharge,
            @Schema(description = "The smallest amount a withdrawal may be.", example = "100.00")
            BigDecimal minimumAmount
    ) {
    }

    @Schema(description = "The worker's bank account, without its number.")
    public record BankAccount(
            @Schema(description = "Whether bank details are saved for the worker.") boolean hasBankAccount,
            @Schema(description = "Whether a withdrawal can be paid to it: verified, with an account number, an IFSC "
                    + "code and the holder's name.")
            boolean verified,
            @Schema(nullable = true, description = "The account number's last 4 characters; left out when there is no "
                    + "number.", example = "5678")
            String accountLast4
    ) {
    }
}
