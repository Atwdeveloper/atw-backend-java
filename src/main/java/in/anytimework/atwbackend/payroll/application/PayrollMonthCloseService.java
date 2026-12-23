package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Governing spec Sec 9.2's "two-step month close" - callable on demand (no {@code @Scheduled} trigger
 * this round, same "a developer/ops decision" precedent as {@code AttendanceService#closeOutMissedDays}).
 * {@link #closeEarnings} and {@link #closeFully} are two SEPARATE, explicit actions (not one generic
 * "advance" state-machine walker) - an admin decides when each of the spec's own two real-world moments
 * (1st 10:00 / 3rd billing) has actually arrived; this class has no scheduling opinion of its own beyond refusing
 * a month that hasn't ended.
 *
 * <p><b>Which credits</b> (plan §18 AJ-17): a close moves the credits whose PAYROLL month is this month, not
 * the credits whose day was worked in it. Credits keep being made after a month ended (a day approved late, a
 * trial released): while the month's earnings are closed they still count in it and start
 * {@code EARNINGS_CLOSED}; once it is fully closed they count in the next month that isn't
 * ({@code PayrollMonths}).</p>
 *
 * <p><b>Only an ended month</b> can be closed (either step): closing the current or a future month is refused
 * with a {@link BusinessRuleException} (422) that names the first day its earnings can be closed. "Ended" is
 * judged by the application clock (IST). An unknown company is still a 404 first.</p>
 *
 * <p><b>Locking.</b> Both actions first take the (company, month) lock exclusively
 * ({@link PayrollMonthCloseRepository#lockMonthForClose}): it waits for the credits being written into the month
 * (each holds it shared) and makes new ones wait until the close commits, so none is left behind in a month that
 * has moved on. Then they lock the {@link PayrollMonthClose} row for the duration (serializes two concurrent close
 * attempts for the same company+month), then the month's credits.</p>
 *
 * <p>Zero permission checks (the admin controller's job, this codebase's standing convention). Both actions are
 * idempotent against a WRONG-STATE call (rejects with {@link IllegalStateException}, surfaced as a 500 by
 * {@code GlobalExceptionHandler} - acceptable here since "close a month twice" is an operator mistake, not an
 * expected business outcome a typed 422 needs to describe to an end user, mirroring {@link PayrollMonthClose}'s
 * own entity-level guard reasoning).</p>
 */
@Service
public class PayrollMonthCloseService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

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
     * earnings become withdrawable." Every still-{@code OPEN} credit of this company and payroll month moves to
     * {@link PayrollCreditStatus#EARNINGS_CLOSED}. A HELD credit (an unpaid trial not decided yet) is not touched:
     * it stays HELD until it is released or forfeited.
     *
     * @throws ResourceNotFoundException when the company doesn't exist
     * @throws BusinessRuleException     when the month hasn't ended yet
     */
    @Transactional
    public PayrollMonthCloseView closeEarnings(UUID companyId, YearMonth yearMonth) {
        requireCompanyExists(companyId);
        requireMonthEnded(yearMonth);
        PayrollMonthClose monthClose = lockedFindOrCreate(companyId, yearMonth);
        monthClose.closeEarnings(clock.instant());
        monthClose = monthCloses.save(monthClose);

        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndPayrollMonthAndStatus(
                companyId, yearMonth.atDay(1), PayrollCreditStatus.OPEN);
        for (PayrollCredit credit : credits) {
            credit.markEarningsClosed(monthClose.getId());
        }
        payrollCredits.saveAll(credits);
        return toView(monthClose, credits.size());
    }

    /**
     * Sec 9.2 stage 2: "Full close - remaining items system-approved at billing." Every credit of this company and
     * payroll month NOT already {@link PayrollCreditStatus#PENDING_WALLET_CREDIT} (i.e. both still-{@code OPEN} AND
     * {@code EARNINGS_CLOSED}) moves to {@link PayrollCreditStatus#PENDING_WALLET_CREDIT} - "remaining
     * items" covers whatever a company never got around to approving during the 1st-3rd window too. After this,
     * a new credit for one of the month's days counts in the next month that isn't fully closed.
     *
     * @throws ResourceNotFoundException when the company doesn't exist
     * @throws BusinessRuleException     when the month hasn't ended yet
     */
    @Transactional
    public PayrollMonthCloseView closeFully(UUID companyId, YearMonth yearMonth) {
        requireCompanyExists(companyId);
        requireMonthEnded(yearMonth);
        PayrollMonthClose monthClose = lockedFindOrCreate(companyId, yearMonth);
        monthClose.closeFully(clock.instant());
        monthClose = monthCloses.save(monthClose);

        List<PayrollCredit> credits = payrollCredits.findByCompanyIdAndPayrollMonthAndStatusIn(companyId,
                yearMonth.atDay(1), List.of(PayrollCreditStatus.OPEN, PayrollCreditStatus.EARNINGS_CLOSED));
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
     * Acquires the exclusive (company, month) advisory lock BEFORE the find-or-create below (see
     * {@link PayrollMonthCloseRepository#lockMonthForClose}'s own Javadoc) - without it, two concurrent
     * FIRST-ever close attempts for the same company+month could both miss the {@code
     * findByCompanyIdAndPeriodMonth} lookup and both try to insert, tripping the table's own
     * {@code uq_payroll_month_close_company_period} unique index on the loser and surfacing as an unhandled
     * 500 instead of the loser simply locking the winner's row like any other concurrent call. The same lock,
     * held shared by every credit being written into the month, keeps credits and the close apart (AJ-17).
     */
    private PayrollMonthClose lockedFindOrCreate(UUID companyId, YearMonth yearMonth) {
        monthCloses.lockMonthForClose(companyId, yearMonth);
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))
                .orElseGet(() -> monthCloses.save(new PayrollMonthClose(companyId, yearMonth)));
        return monthCloses.findByIdForUpdate(monthClose.getId())
                .orElseThrow(() -> new IllegalStateException("PayrollMonthClose " + monthClose.getId() + " vanished mid-transaction"));
    }

    private void requireCompanyExists(UUID companyId) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
    }

    /**
     * A month can be closed only once it has ended, by the application clock (IST): its days are still being worked
     * and credited until then. Plan §18 AP-7.
     */
    private void requireMonthEnded(YearMonth month) {
        if (!LocalDate.now(clock).isAfter(month.atEndOfMonth())) {
            throw new BusinessRuleException(MONTH.format(month) + " hasn't ended yet, so it can't be closed. "
                    + "Its earnings can be closed from " + DAY.format(month.plusMonths(1).atDay(1)) + ".");
        }
    }

    private static PayrollMonthCloseView toView(PayrollMonthClose m, int creditsAdvanced) {
        return new PayrollMonthCloseView(m.getId(), m.getCompanyId(), m.getYearMonth(), m.getState(), m.getEarningsClosedAt(),
                m.getFullyClosedAt(), m.getTrrn(), m.getChallanNumber(), m.getChallanFiledAt(), creditsAdvanced);
    }
}
