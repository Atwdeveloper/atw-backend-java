package in.anytimework.atwbackend.payroll.application.lookup;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What correcting one credited day to its corrected facts posts, or would post (plan §18 AS): one
 * {@link CreditCorrection} for each of the day's credits whose amounts change, each the difference between what the
 * day should pay and what is already posted for that credit, line by line. Money values are kept to 6 decimals, like
 * every credit amount, and are signed: a negative change takes money back. A negative change that starts RELEASED
 * lowers what the worker can withdraw from the wallet ({@link #balanceImpact}); an admin's correction that would take
 * the worker below zero is refused (wallet v1, slice 3).
 *
 * <p>Credit types and statuses are plain strings ({@code CreditType}, {@code PayrollCreditStatus} and
 * {@code ReleaseKind} names) because callers such as attendance may only use payroll's lookup package.</p>
 *
 * @param vacancyApplicationId the assignment
 * @param date                 the day worked that is corrected
 * @param corrections          the day's credits that change, in the order they are posted (by payroll month, then
 *                             the day credit before its Extra Pay credits); empty when nothing changes
 * @param newCreditTypes       credit types the corrected facts give the day that it has no credit of yet (for example
 *                             {@code OVERTIME} once overtime minutes are added): a correction never makes them; the
 *                             normal crediting does, once attendance sends the corrected day again
 * @param notCorrected         why a credit of the day is left as it is, in words: a forfeited credit (its unpaid trial
 *                             wasn't passed) is never corrected
 * @param grossChange          the sum of the corrections' gross changes
 * @param netChange            the sum of the corrections' net changes
 * @param fingerprint          SHA-256 (64 lower-case hex digits) of what would be posted: give it back in
 *                             {@link CorrectionMeta#expectedFingerprint()}, so a correction is only posted if nothing
 *                             changed since it was reviewed
 * @param balanceImpact        what the correction does to the money the worker can withdraw, on the preview only:
 *                             {@code null} when it doesn't lower their RELEASED pay (and on what a posting returns).
 *                             Not in the fingerprint: the balance is checked again, under the wallet's lock, when the
 *                             correction is posted
 */
public record CorrectionPreview(UUID vacancyApplicationId, LocalDate date, List<CreditCorrection> corrections,
                                List<String> newCreditTypes, List<String> notCorrected, BigDecimal grossChange,
                                BigDecimal netChange, String fingerprint,
                                ReleasedPayGuard.BalanceImpact balanceImpact) {

    public CorrectionPreview {
        Objects.requireNonNull(vacancyApplicationId, "vacancyApplicationId");
        Objects.requireNonNull(date, "date");
        corrections = List.copyOf(corrections);
        newCreditTypes = List.copyOf(newCreditTypes);
        notCorrected = List.copyOf(notCorrected);
        Objects.requireNonNull(grossChange, "grossChange");
        Objects.requireNonNull(netChange, "netChange");
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    /** A preview without a balance impact (what payroll works out before it asks the wallet). */
    public CorrectionPreview(UUID vacancyApplicationId, LocalDate date, List<CreditCorrection> corrections,
                             List<String> newCreditTypes, List<String> notCorrected, BigDecimal grossChange,
                             BigDecimal netChange, String fingerprint) {
        this(vacancyApplicationId, date, corrections, newCreditTypes, notCorrected, grossChange, netChange,
                fingerprint, null);
    }

    /** This preview with {@code impact} as its {@link #balanceImpact}. */
    public CorrectionPreview withBalanceImpact(ReleasedPayGuard.BalanceImpact impact) {
        return new CorrectionPreview(vacancyApplicationId, date, corrections, newCreditTypes, notCorrected,
                grossChange, netChange, fingerprint, impact);
    }

    /**
     * The change to one credit of the day: a new CORRECTION credit referencing it.
     *
     * @param originalCreditId       the credit corrected (never itself a correction)
     * @param creditType             the corrected credit's type, e.g. {@code DAY}
     * @param payrollMonth           the month the correction is paid in: the original's payroll month while that month
     *                               isn't released, else the first later month that isn't
     * @param status                 how the correction starts: {@code HELD} (the original is held for an unpaid trial),
     *                               {@code PENDING} (Salary pay waiting for its month's release or the worker's
     *                               exit) or {@code RELEASED}
     * @param releaseKind            {@code AT_ONCE} (Daily, Hourly, Piece Rate) or {@code EXIT} (Salary, the worker's
     *                               exit covers the day) when {@code RELEASED}; else {@code null}
     * @param grossChange            the change in gross pay: the sum of the earning changes
     * @param workerStatutoryChange  the change in the worker's statutory deductions (after any ceiling cut)
     * @param companyStatutoryChange the change in the company's statutory contributions
     * @param fundChange             the change in what goes into the Benefit funds
     * @param minWageTopUpChange     the change in the minimum-wage top-up
     * @param netChange              gross change − worker statutory change − fund change (a correction takes and
     *                               refunds no deductions)
     * @param earnings               the earning changes, one per component that changes
     * @param statutory              the statutory changes, one per row that changes
     * @param warnings               what staff should know, in words: a ceiling cut, or deductions that no longer fit
     *                               the walls
     */
    public record CreditCorrection(UUID originalCreditId, String creditType, YearMonth payrollMonth, String status,
                                   String releaseKind, BigDecimal grossChange, BigDecimal workerStatutoryChange,
                                   BigDecimal companyStatutoryChange, BigDecimal fundChange,
                                   BigDecimal minWageTopUpChange, BigDecimal netChange, List<EarningChange> earnings,
                                   List<StatutoryChange> statutory, List<String> warnings) {

        public CreditCorrection {
            earnings = List.copyOf(earnings);
            statutory = List.copyOf(statutory);
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * The change on one earning component.
     *
     * @param extraPayPart whether it is the on-top Extra Pay part of an Included benefit (a component can have both)
     * @param amount       the change, either sign, never 0
     */
    public record EarningChange(UUID payComponentId, boolean extraPayPart, BigDecimal amount) {
    }

    /**
     * The change on one statutory row.
     *
     * @param paidBy       {@code WORKER} or {@code COMPANY}
     * @param baseChange   the change in the wages the row is worked out on
     * @param amountChange the change actually posted: an increase may be cut by the row's monthly wage ceiling
     * @param notDeducted  the part of an increase the ceiling cut this time (0 or more); it is never collected later
     */
    public record StatutoryChange(UUID statutoryComponentId, String paidBy, BigDecimal baseChange,
                                  BigDecimal amountChange, BigDecimal notDeducted) {
    }
}
