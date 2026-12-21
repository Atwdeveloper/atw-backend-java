package in.anytimework.atwbackend.payroll.credit.api.admin.dto;

import in.anytimework.atwbackend.payroll.application.lookup.DeductionAmount;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditDetailView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Every {@link PayrollCreditResponse} field plus what explains the credit (design §20.4): the versions it used, its
 * earning and statutory lines, the deductions it took (with their reasons) and the snapshot of the settings and facts.
 * The line items are flat, API-safe records shared with the application layer (no entity inside), the same way
 * {@code deductions} reuses {@link DeductionAmount}.
 */
public record PayrollCreditDetailResponse(
        UUID id,
        UUID vacancyApplicationId,
        UUID workerId,
        UUID companyId,
        @Schema(nullable = true) UUID attendanceId,
        LocalDate creditDate,
        CreditType creditType,
        boolean trial,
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
        @Schema(nullable = true) UUID payrollMonthCloseId,
        @Schema(nullable = true) UUID correctsCreditId,
        Instant createdAt,
        @Schema(description = "The vacancy lock period, Pay Structure version (id and number) and minimum wage rate "
                + "the credit used.")
        PayrollCreditDetailView.Versions versions,
        @Schema(description = "One line per Pay Structure component paid, in the version's screen order; names are "
                + "the version's. goesTo = WALLET, or FUND for a Benefit paid into its fund (which fund = kind).")
        List<PayrollCreditDetailView.EarningLine> earnings,
        @Schema(description = "One line per statutory row worked out, with the rate row used (name, report field, "
                + "rate). A ₹0 line is kept when its note explains it (e.g. capped at the ceiling).")
        List<PayrollCreditDetailView.StatutoryLine> statutory,
        @Schema(description = "What each worker deduction actually took from this credit (after the walls), with "
                + "its reason.")
        List<DeductionAmount> deductions,
        @Schema(type = "object", description = "The settings and facts the engine used, as saved with the credit "
                + "(settings, monthDays, facts, statutoryVersions, eligibility, structureNotes).")
        Object snapshot
) {
    public static PayrollCreditDetailResponse from(PayrollCreditDetailView d) {
        PayrollCreditView v = d.credit();
        return new PayrollCreditDetailResponse(v.id(), v.vacancyApplicationId(), v.workerId(), v.companyId(),
                v.attendanceId(), v.creditDate(), v.creditType(), v.trial(), v.status(), v.grossAmount(),
                v.workerStatutoryTotal(), v.companyStatutoryTotal(), v.fundTotal(), v.totalDeductionsApplied(),
                v.netAmount(), v.minWageTopUp(), v.belowMinimumWage(), v.overtimeMinutes(), v.payrollMonthCloseId(),
                v.correctsCreditId(), v.createdAt(), d.versions(), d.earnings(), d.statutory(), d.deductions(),
                d.snapshot());
    }
}
