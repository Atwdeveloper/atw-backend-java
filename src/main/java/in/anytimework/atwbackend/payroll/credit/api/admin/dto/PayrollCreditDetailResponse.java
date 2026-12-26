package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditDetailView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Every {@link PayrollCreditResponse} field plus what explains the credit (design §20.4): its correction chain (plan
 * §18 AS-65), the versions it used, its earning and statutory lines, the deductions it took (with their reasons) and
 * the snapshot of the settings and facts. The line items and chain blocks are flat, API-safe records shared with the
 * application layer (no entity inside), the same way {@code deductions} reuses {@link DeductionAmount}. Empty fields
 * are left out of the JSON ({@code spring.jackson.default-property-inclusion=non_null}).
 */
public record PayrollCreditDetailResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        @Schema(nullable = true) UUID attendanceId,
        @Schema(description = "The day worked (the work date).")
        LocalDate creditDate,
        @Schema(description = "The month the credit is paid in (yyyy-MM). Normally the work month; a credit made, or "
                + "released from HELD, after the company's work month was fully closed is paid in the first later "
                + "month that isn't fully closed.", example = "2026-12")
        YearMonth payrollMonth,
        CreditType creditType,
        @Schema(description = "The vacancy type the credit was paid under: SALARY, DAILY, HOURLY or PIECE_RATE. Only "
                + "Salary pay waits (PENDING) for its month's release or the worker's exit.", example = "SALARY")
        PayStructureType vacancyType,
        boolean trial,
        @Schema(description = "The credit's money state: HELD (unpaid trial, not payable yet), PENDING (Salary, waits "
                + "for its month's release or the exit), RELEASED (officially credited; the future wallet reads "
                + "these) or FORFEITED (the unpaid trial failed).", example = "RELEASED")
        PayrollCreditStatus status,
        BigDecimal grossAmount,
        BigDecimal workerStatutoryTotal,
        BigDecimal companyStatutoryTotal,
        BigDecimal fundTotal,
        BigDecimal totalDeductionsApplied,
        BigDecimal netAmount,
        BigDecimal minWageTopUp,
        boolean belowMinimumWage,
        @Schema(nullable = true) Integer overtimeMinutes,
        @Schema(description = "Why a RELEASED credit was released: AT_ONCE (Daily, Hourly or Piece Rate pay), "
                + "MONTH_RELEASE (Salary pay, with its payroll month) or EXIT (Salary pay, at the worker's exit). "
                + "Empty unless the status is RELEASED.", nullable = true, example = "EXIT")
        ReleaseKind releaseKind,
        @Schema(description = "When the credit was released. Empty unless the status is RELEASED.", nullable = true)
        Instant releasedAt,
        @Schema(description = "The credit a CORRECTION fixes (a CORRECTION is made by an approved attendance "
                + "correction, step 2a-2); empty for every other type.", nullable = true)
        UUID correctsCreditId,
        Instant createdAt,
        @Schema(description = "The correction a CORRECTION credit was posted under (its payrollCorrectionId on the "
                + "corrections list); empty for every other type.", nullable = true)
        UUID payrollCorrectionId,
        @Schema(description = "True for a RELEASED correction whose net is below zero: pay already released that is "
                + "owed back. It is already inside the released totals; no money moves until the wallet exists. "
                + "Always false for a credit that isn't a correction.")
        boolean toRecover,
        @Schema(description = "CORRECTION credits only: the correction's approval record (source ATTENDANCE: the "
                + "attendance request, the reason, what changed, the maker and the checker, whether the maker approved "
                + "it themselves, when it was posted; source LATE_NOTICE: a late government notice's arrears, with "
                + "the notice's statutoryCategoryVersionId, the reason and the rate changes, and no approval, maker "
                + "or checker). Empty for every other type.", nullable = true)
        PayrollCreditDetailView.CorrectionHeader correction,
        @Schema(description = "CORRECTION credits only: the credit it corrects (its type, day, payroll month, "
                + "status and amounts). Empty for every other type.", nullable = true)
        PayrollCreditDetailView.OriginalCredit original,
        @Schema(description = "Every credit except a CORRECTION: the corrections posted against it, oldest first "
                + "(an empty list when none). Each correction's amounts are signed changes. Left out for a "
                + "CORRECTION credit.", nullable = true)
        List<PayrollCreditDetailView.CorrectionCredit> corrections,
        @Schema(description = "The vacancy lock period, Pay Structure version (id and number) and minimum wage rate "
                + "the credit used.")
        PayrollCreditDetailView.Versions versions,
        @Schema(description = "One line per Pay Structure component paid, in the version's screen order; names are "
                + "the version's. goesTo = WALLET, or FUND for a Benefit paid into its fund (which fund = kind).")
        List<PayrollCreditDetailView.EarningLine> earnings,
        @Schema(description = "One line per statutory row worked out, with the rate row used (name, report field, "
                + "rate). A ₹0 line is kept when its note explains it (e.g. capped at the ceiling). lineKind = "
                + "CALCULATED (worked out by the engine; every line of an original credit), CORRECTION (a "
                + "correction's change on that row, either sign) or ARREARS (a late government notice's rate change "
                + "on the original's saved base, either sign; baseAmount 0, the note says the base and both rates).")
        List<PayrollCreditDetailView.StatutoryLine> statutory,
        @Schema(description = "What each worker deduction actually took from this credit (after the walls), with "
                + "its reason.")
        List<DeductionAmount> deductions,
        @Schema(types = {"object"}, additionalProperties = Schema.AdditionalPropertiesValue.TRUE,
                description = "The settings and facts the engine used, saved with the credit: a JSON object with "
                        + "`settings`, `monthDays`, `facts`, `statutoryVersions`, `eligibility` and "
                        + "`structureNotes`. For support and audit screens: show it as read-only JSON and build "
                        + "no logic on its inner keys.")
        Object snapshot
) {
    public static PayrollCreditDetailResponse from(PayrollCreditDetailView d) {
        PayrollCreditView v = d.credit();
        return new PayrollCreditDetailResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(),
                v.attendanceId(), v.creditDate(), v.payrollMonth(), v.creditType(), v.vacancyType(), v.trial(),
                v.status(), v.grossAmount(), v.workerStatutoryTotal(), v.companyStatutoryTotal(), v.fundTotal(),
                v.totalDeductionsApplied(), v.netAmount(), v.minWageTopUp(), v.belowMinimumWage(), v.overtimeMinutes(),
                v.releaseKind(), v.releasedAt(), v.correctsCreditId(), v.createdAt(), d.payrollCorrectionId(),
                d.toRecover(), d.correction(), d.original(), d.corrections(), d.versions(), d.earnings(),
                d.statutory(), d.deductions(), d.snapshot());
    }
}
