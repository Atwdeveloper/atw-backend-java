package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;

/**
 * One CORRECTION credit posted under a correction's header ({@link PostedCorrection}, plan §18 AS): the difference it
 * made to one of the day's credits, the month it is paid in and its money state.
 *
 * @param creditId            the CORRECTION credit
 * @param correctsCreditId    the credit it corrects (the day's original)
 * @param correctedCreditType that credit's type ({@code DAY}, {@code SALARY_DAY}, {@code OVERTIME}, ...)
 * @param payrollMonth        the month the correction is paid in (the original's while it isn't released, else a later
 *                            one, plan §18 AS Q1)
 * @param status              its money state: {@code HELD}, {@code PENDING}, {@code RELEASED} or {@code FORFEITED}
 * @param releaseKind         how it was released ({@code AT_ONCE}, {@code MONTH_RELEASE}, {@code EXIT}); {@code null}
 *                            until it is
 * @param grossChange         the change to the day's gross, either sign, at the scale it is stored (6)
 * @param netChange           the change to the day's net, either sign, at the scale it is stored (6)
 * @param toRecover           a RELEASED correction that takes money back ({@code netChange} below zero): money to
 *                            recover from the worker (plan §18 AS Q2, AS-65); no money moves until the wallet exists
 */
public record PostedCorrectionCredit(UUID creditId, UUID correctsCreditId, String correctedCreditType,
                                     YearMonth payrollMonth, String status, String releaseKind, BigDecimal grossChange,
                                     BigDecimal netChange, boolean toRecover) {

    /** @throws NullPointerException when an id, the month, the status or an amount is missing (its name is said) */
    public PostedCorrectionCredit {
        Objects.requireNonNull(creditId, "creditId");
        Objects.requireNonNull(correctsCreditId, "correctsCreditId");
        Objects.requireNonNull(payrollMonth, "payrollMonth");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(grossChange, "grossChange");
        Objects.requireNonNull(netChange, "netChange");
    }

    /** The credit as posted, with {@code toRecover} worked out: RELEASED and a net change below zero. */
    public static PostedCorrectionCredit of(UUID creditId, UUID correctsCreditId, String correctedCreditType,
                                            YearMonth payrollMonth, String status, String releaseKind,
                                            BigDecimal grossChange, BigDecimal netChange) {
        boolean toRecover = "RELEASED".equals(status) && netChange.signum() < 0;
        return new PostedCorrectionCredit(creditId, correctsCreditId, correctedCreditType, payrollMonth, status,
                releaseKind, grossChange, netChange, toRecover);
    }
}
