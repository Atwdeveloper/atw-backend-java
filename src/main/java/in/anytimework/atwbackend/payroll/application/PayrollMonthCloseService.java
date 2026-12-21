package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Governing spec Sec 9.2's "two-step month close" - callable on demand (no {@code @Scheduled} trigger
 * this round, same "a developer/ops decision" precedent as {@code AttendanceService#closeOutMissedDays}).
 * {@link #closeEarnings} and {@link #closeFully} are two SEPARATE, explicit actions (not one generic
 * "advance" state-machine walker) - an admin decides when each of the spec's own two real-world moments
 * (1st 10:00 / 3rd billing) has actually arrived; this class has no calendar/scheduling opinion of its own.
 *
 * <p>Zero permission checks (the admin controller's job, this codebase's standing convention). Both
 * actions lock the {@link PayrollMonthClose} row for the duration (serializes two concurrent close
 * attempts for the same company+month) and are idempotent against a WRONG-STATE call (rejects with
 * {@link IllegalStateException}, surfaced as a 500 by {@code GlobalExceptionHandler} - acceptable here
 * since "close a month twice" is an operator mistake, not an expected business outcome a typed 422 needs
 * to describe to an end user, mirroring {@link PayrollMonthClose}'s own entity-level guard reasoning).</p>
 */
@Service
public class PayrollMonthCloseService {

    private final PayrollMonthCloseRepository monthCloses;
    private final PayrollCreditRepository payrollCredits;
    private final CompanyLookupService companyLookup;
    private final Clock clock;

    public PayrollMonthCloseService(PayrollMonthCloseRepository monthCloses, PayrollCreditRepository payrollCredits,
                                    CompanyLookupService companyLookup, Clock clock) {
        this.monthCloses = monthCloses;
        this.payrollCredits = payrollCredits;
        this.companyLookup = companyLookup;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PayrollMonthCloseView get(UUID companyId, YearMonth yearMonth) {
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))
                .orElseThrow(() -> new ResourceNotFoundException("No month-close record yet for this company and month - nothing has been closed."));
        return toView(monthClose, 0);
    }

    /**
     * Sec 9.2 stage 1: "Earnings close - no new attendance for the month. Salary workers' approved pending
     * earnings become withdrawable." Every still-{@code OPEN} credit for this company+month moves to
     * {@link PayrollCreditStatus#EARNINGS_CLOSED}. A HELD credit (an unpaid trial not decided yet) is not touched:
     * it stays HELD until the sweep releases or forfeits it.
     */
    @Transactional
    public PayrollMonthCloseView closeEarnings(UUID companyId, YearMonth yearMonth) {
        requireCompanyExists(companyId);
        PayrollMonthClose monthClose = lockedFindOrCreate(companyId, yearMonth);
        monthClose.closeEarnings(clock.instant());
        monthClose = monthCloses.save(monthClose);

        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndCreditDateBetweenAndStatus(
                companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth(), PayrollCreditStatus.OPEN);
        for (PayrollCredit credit : credits) {
            credit.markEarningsClosed(monthClose.getId());
        }
        payrollCredits.saveAll(credits);
        return toView(monthClose, credits.size());
    }

    /**
     * Sec 9.2 stage 2: "Full close - remaining items system-approved at billing." Every credit NOT already
     * {@link PayrollCreditStatus#PENDING_WALLET_CREDIT} (i.e. both still-{@code OPEN} AND
     * {@code EARNINGS_CLOSED}) moves to {@link PayrollCreditStatus#PENDING_WALLET_CREDIT} - "remaining
     * items" covers whatever a company never got around to approving during the 1st-3rd window too.
     */
    @Transactional
    public PayrollMonthCloseView closeFully(UUID companyId, YearMonth yearMonth) {
        requireCompanyExists(companyId);
        PayrollMonthClose monthClose = lockedFindOrCreate(companyId, yearMonth);
        monthClose.closeFully(clock.instant());
        monthClose = monthCloses.save(monthClose);

        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndCreditDateBetweenAndStatusIn(companyId,
                yearMonth.atDay(1), yearMonth.atEndOfMonth(), List.of(PayrollCreditStatus.OPEN, PayrollCreditStatus.EARNINGS_CLOSED));
        for (PayrollCredit credit : credits) {
            credit.markFullyClosed(monthClose.getId());
        }
        payrollCredits.saveAll(credits);
        return toView(monthClose, credits.size());
    }

    /** Sec 9.4: "last page carries TRRN and challan details" - a manual admin entry, never computed (see {@link PayrollMonthClose#recordChallanDetails}'s own Javadoc). */
    @Transactional
    public PayrollMonthCloseView recordChallanDetails(UUID companyId, YearMonth yearMonth, String trrn, String challanNumber,
                                                       LocalDate challanFiledAt) {
        if (trrn == null && challanNumber == null && challanFiledAt == null) {
            throw new ValidationException("At least one of trrn/challanNumber/challanFiledAt must be given.");
        }
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))
                .orElseThrow(() -> new ResourceNotFoundException("No month-close record yet for this company and month."));
        monthClose.recordChallanDetails(trrn, challanNumber, challanFiledAt);
        return toView(monthCloses.save(monthClose), 0);
    }

    /**
     * Acquires a Postgres advisory lock on (company, month) BEFORE the find-or-create below (see
     * {@link PayrollMonthCloseRepository#acquireMonthCloseLock}'s own Javadoc) - without it, two concurrent
     * FIRST-ever close attempts for the same company+month could both miss the {@code
     * findByCompanyIdAndPeriodMonth} lookup and both try to insert, tripping the table's own
     * {@code uq_payroll_month_close_company_period} unique index on the loser and surfacing as an unhandled
     * 500 instead of the loser simply locking the winner's row like any other concurrent call.
     */
    private PayrollMonthClose lockedFindOrCreate(UUID companyId, YearMonth yearMonth) {
        monthCloses.acquireMonthCloseLock(monthCloseLockKey(companyId, yearMonth));
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))
                .orElseGet(() -> monthCloses.save(new PayrollMonthClose(companyId, yearMonth)));
        return monthCloses.findByIdForUpdate(monthClose.getId())
                .orElseThrow(() -> new IllegalStateException("PayrollMonthClose " + monthClose.getId() + " vanished mid-transaction"));
    }

    /**
     * Combines the company's UUID with the calendar month into one lock key - bitwise-complemented to keep it
     * apart from the credit writer's per-assignment advisory locks ({@code PayrollCreditRepository#lockAssignment},
     * keyed on the assignment id's bits). Advisory lock keys are one shared space, so a rare collision is
     * possible; it only makes one transaction wait for the other, never a wrong result.
     */
    private static long monthCloseLockKey(UUID companyId, YearMonth yearMonth) {
        long monthOrdinal = yearMonth.getYear() * 12L + yearMonth.getMonthValue();
        return ~(companyId.getMostSignificantBits() ^ companyId.getLeastSignificantBits() ^ monthOrdinal);
    }

    private void requireCompanyExists(UUID companyId) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
    }

    private static PayrollMonthCloseView toView(PayrollMonthClose m, int creditsAdvanced) {
        return new PayrollMonthCloseView(m.getId(), m.getCompanyId(), m.getYearMonth(), m.getState(), m.getEarningsClosedAt(),
                m.getFullyClosedAt(), m.getTrrn(), m.getChallanNumber(), m.getChallanFiledAt(), creditsAdvanced);
    }
}
