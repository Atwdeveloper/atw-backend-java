package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.domain.CorrectionSource;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * One credit with everything that explains it (design §20.4, spec §0.2 "every amount can be explained later"): the
 * header ({@link PayrollCreditView}), its correction chain (plan §18 AS-65), the versions it used, its earning,
 * statutory and deduction lines, and the snapshot of the settings and facts the engine used. Only the single-credit
 * detail builds this (one query per line table, and at most three for the chain); the list never does.
 *
 * <p><b>The chain</b> (step 2a-2). A {@link CreditType#CORRECTION} credit shows the correction it was posted under
 * ({@code correction}: the approval record) and the credit it corrects ({@code original}); an original credit lists
 * the corrections posted against it ({@code corrections}). Each side leaves the other side's fields empty.</p>
 *
 * <p><b>Month-end adjustments</b> (step 2b, plan §18 AU). A {@link CreditType#MONTH_END_ADJUSTMENT} credit also has
 * {@code monthEndAdjustment}: how its amount was worked out, read from its snapshot. It has one earning line (no
 * component), no statutory lines and no deductions, and nothing is posted against it (its {@code corrections} list is
 * empty): a later change to the month posts a new difference row instead.</p>
 *
 * @param credit              the header, exactly as the list shows it
 * @param payrollCorrectionId the correction header a CORRECTION credit was posted under; empty for every other credit
 * @param toRecover           a RELEASED correction or month-end adjustment with a negative net: pay already released
 *                            that is owed back (plan §18 AS-10, {@link PayrollCreditView#isToRecover}); always false
 *                            for every other credit
 * @param correction          CORRECTION credits only: the correction's approval record; empty for an original
 * @param original            CORRECTION credits only: the credit it corrects; empty for an original
 * @param corrections         original credits only: the CORRECTION credits posted against it, oldest first, an empty
 *                            list when none; empty ({@code null}) for a correction
 * @param versions            the rule versions the credit used
 * @param earnings            one line per Pay Structure component paid, in the version's screen order (a month-end
 *                            adjustment: its one line, without a component)
 * @param statutory           one line per statutory row worked out (a ₹0 line is kept when its note explains it, e.g.
 *                            capped)
 * @param deductions          what each worker deduction actually took from this credit, with its reason (after the
 *                            walls)
 * @param monthEndAdjustment  MONTH_END_ADJUSTMENT credits only: how the amount was worked out (step 2b); empty for
 *                            every other credit, and when the saved snapshot can't be read as one (the raw
 *                            {@code snapshot} still shows it)
 * @param snapshot            the JSON saved with the credit ({@code payroll_credit.settings_snapshot}): settings,
 *                            facts, statutory versions and eligibility decisions (a month-end adjustment: the month's
 *                            facts and every step of its arithmetic)
 */
public record PayrollCreditDetailView(PayrollCreditView credit, UUID payrollCorrectionId, boolean toRecover,
                                      CorrectionHeader correction, OriginalCredit original,
                                      List<CorrectionCredit> corrections, Versions versions,
                                      List<EarningLine> earnings, List<StatutoryLine> statutory,
                                      List<DeductionAmount> deductions, MonthEndAdjustmentView monthEndAdjustment,
                                      JsonNode snapshot) {

    /**
     * The versions a credit used (plan §18 AI-20).
     *
     * @param vacancyPayStructureId the vacancy's lock period (it leads to the company's values)
     * @param payStructureVersionId the Pay Structure version
     * @param payStructureVersionNo that version's number inside its Pay Structure
     * @param minimumWageRateId     the minimum wage rate in force
     */
    public record Versions(UUID vacancyPayStructureId, UUID payStructureVersionId, Integer payStructureVersionNo,
                           UUID minimumWageRateId) {
    }

    /**
     * One earning line. {@code name}, {@code payslipName} and {@code kind} are the component's on the credit's own Pay
     * Structure version (empty for a line without a component: a month-end adjustment's, step 2b).
     *
     * @param insidePayRate whether the component is inside the pay rate (a breakup part) or paid on top
     * @param extraPayPart  whether this is the Extra Pay part of a component (paid by an Extra Pay credit)
     * @param goesTo        WALLET, or FUND for a Benefit paid into its fund (which fund = the component kind)
     */
    public record EarningLine(UUID payComponentId, String name, String payslipName, ComponentKind kind,
                              PaySection section, EarningLineKind lineKind, boolean insidePayRate,
                              boolean extraPayPart, PayDestination goesTo, BigDecimal amount) {
    }

    /**
     * One statutory line. {@code categoryCode}, {@code name}, {@code reportField} and {@code ratePercent} come from the
     * rate row the credit used ({@code statutory_component_rate}), which never changes once in force.
     *
     * @param lineKind    CALCULATED (worked out by the engine: every line of an original credit, never negative),
     *                    CORRECTION (a correction's change on that statutory row, either sign; plan §18 AS) or ARREARS
     *                    (a late government notice's rate change on the original's saved base, either sign; its rate
     *                    row is the notice's, step 2a-3)
     * @param reportField where the amount goes in the ECR / ESIC file
     * @param baseAmount  the wages the rate was applied to (a CORRECTION line: the change in them; an ARREARS line: 0,
     *                    as no wages change; the base and rates it used are in the note)
     * @param note        why the line is what it is (e.g. capped at the ceiling, moved at age 58; an ARREARS line:
     *                    "Arrears: ₹10,000.00 × (1.00% − 0.75%), late government notice of 20-May-2026"); usually empty
     */
    public record StatutoryLine(UUID statutoryComponentId, UUID statutoryComponentRateId, String categoryCode,
                                String name, StatutoryLineKind lineKind, PaidBy paidBy, String reportField,
                                BigDecimal ratePercent, BigDecimal baseAmount, BigDecimal amount, String note) {
    }

    /**
     * The correction a CORRECTION credit was posted under: its approval record ({@code payroll_correction}, plan §18
     * AS-61, AS-65). Admin names are resolved in one batch through identity's lookup; an admin id that no longer
     * resolves shows as "Unknown admin". A late government notice's arrears (step 2a-3) have no approval and no maker
     * or checker: payroll posts them itself, so those fields are empty and {@code selfApproved} is false.
     *
     * @param id                         the correction header (the credit's {@code payrollCorrectionId})
     * @param source                     what asked for it: ATTENDANCE (an approved attendance correction) or
     *                                   LATE_NOTICE (a late government notice's arrears)
     * @param attendanceApprovalId       the attendance correction request that was approved; empty for LATE_NOTICE
     * @param statutoryCategoryVersionId the late notice (statutory version) the arrears are for; empty for ATTENDANCE
     * @param reason                     why the day was corrected, as the maker wrote it (LATE_NOTICE: the notice and
     *                                   its reason)
     * @param changeSummary              what changed, as attendance wrote it (times in IST, e.g. "Check-out 17:00 →
     *                                   18:00"; LATE_NOTICE: the rate changes); empty for a header written without one
     * @param requestedByAdminId         the maker (empty when that admin was deleted, and for LATE_NOTICE)
     * @param requestedBy                the maker, resolved for display; empty when {@code requestedByAdminId} is
     * @param approvedByAdminId          the checker (the maker too for a self-approval; empty for LATE_NOTICE)
     * @param approvedBy                 the checker, resolved for display; empty when {@code approvedByAdminId} is
     * @param selfApproved               the maker approved it themselves when submitting (allowed only when no other
     *                                   admin could approve and the change was small, plan §18 AS-55)
     * @param postedAt                   when the correction was posted (the header's creation time)
     */
    public record CorrectionHeader(UUID id, CorrectionSource source, UUID attendanceApprovalId,
                                   UUID statutoryCategoryVersionId, String reason, String changeSummary,
                                   UUID requestedByAdminId, ActorRef requestedBy, UUID approvedByAdminId,
                                   ActorRef approvedBy, boolean selfApproved, Instant postedAt) {
    }

    /**
     * The original credit a CORRECTION credit corrects (never another correction).
     *
     * @param creditDate   the day worked
     * @param payrollMonth the month the original is paid in
     * @param status       the original's money state
     */
    public record OriginalCredit(UUID id, CreditType creditType, LocalDate creditDate, YearMonth payrollMonth,
                                 PayrollCreditStatus status, BigDecimal grossAmount, BigDecimal netAmount) {
    }

    /**
     * One CORRECTION credit posted against an original. Its amounts are the signed changes (6 decimals).
     *
     * @param payrollCorrectionId the correction header it was posted under
     * @param payrollMonth        the month the correction is paid in (never before the original's)
     * @param toRecover           a RELEASED correction with a negative net (plan §18 AS-10)
     * @param createdAt           when it was posted
     */
    public record CorrectionCredit(UUID id, UUID payrollCorrectionId, YearMonth payrollMonth,
                                   PayrollCreditStatus status, BigDecimal grossAmount, BigDecimal netAmount,
                                   boolean toRecover, Instant createdAt) {
    }
}
