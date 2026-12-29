package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.MonthReleaser.MonthReleaseOutcome;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.MonthOverviewRow;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository.WorkerTotals;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthEndRounder;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresService;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.payroll.monthend.domain.PayrollWorkerMonthRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A company's payroll month after it ends (spec §9.2's two-step month close, plan §18 AJ-20, AR-4 to AR-7): "Release
 * last month" ({@link #closeEarnings}, also for every company at once, {@link #closeEarningsForAllCompanies}), then
 * "Close fully" ({@link #closeFully}); plus the month view, the month overview of every company, and the challan
 * details. Every action is on demand. The nightly job on billing day releases a month nobody released
 * ({@code PayrollSalaryReleaseService}), but no job ever fully closes a month.
 *
 * <p><b>Release</b> (the earnings close) is the moment the month's Salary pay is officially credited: the month's
 * close row becomes EARNINGS_CLOSED and every PENDING credit paid in the month becomes RELEASED (kind MONTH_RELEASE),
 * in one bulk UPDATE ({@link MonthReleaser}, shared with the nightly job). A Salary credit made later in the released
 * month (a day approved between the 1st and billing day) starts RELEASED. Daily, Hourly and Piece Rate pay was
 * released when it was made, so for those the release only closes the month's earnings. Pressing Release again is
 * safe: 200 with {@code changed = false}.</p>
 *
 * <p><b>Close fully</b> touches no credit: it marks the month FULLY_CLOSED, after which a credit made for one of its
 * days counts in the next month that isn't fully closed (plan §18 AJ-17). It needs the month released first, and it
 * is refused before the month's billing day (owner, 24 Dec 2026): until then companies can still approve the month's
 * attendance, and on billing day the system approves what is left. Closing fully again is safe too.</p>
 *
 * <p><b>Which credits</b> (plan §18 AJ-17): a release moves the credits whose PAYROLL month is this month, not the
 * credits whose day was worked in it.</p>
 *
 * <p><b>Only an ended month</b> can be released or closed: the current or a future month is refused with a
 * {@link BusinessRuleException} (422) naming the first day it can be released. "Ended" and "billing day" are judged by
 * the application clock (IST). An unknown or deleted company is a 404 first (the all-companies release starts from
 * the credits instead, so a deleted company's month is released too).</p>
 *
 * <p><b>Locking.</b> Each action takes the (company, month) lock exclusively
 * ({@link PayrollMonthCloseRepository#lockMonthForClose}) before it reads the close row and locks it: the lock waits
 * for the credits being written into the month (each holds it shared) and makes new ones wait until the action
 * commits, so no credit is left Pending in a released month, and two releases (two admins, or an admin and the
 * nightly job) run one after the other: the second finds the month released and changes nothing.</p>
 *
 * <p>Zero permission checks (the admin controller's job, {@code payroll.close_month}).</p>
 */
@Service
public class PayrollMonthCloseService {

    private static final Logger log = LoggerFactory.getLogger(PayrollMonthCloseService.class);

    /** The 400 for a sorted overview request. */
    static final String OVERVIEW_SORT_REFUSED =
            "The month overview has a fixed order (most Pending first) and can't be sorted.";
    /** The reason the all-companies release gives for a failure that isn't a business rule (details in the log). */
    static final String UNEXPECTED_ERROR = "Unexpected error; see the server log.";

    private static final String UNKNOWN_COMPANY = "Unknown company";
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");

    private final PayrollMonthCloseRepository monthCloses;
    private final PayrollCreditRepository payrollCredits;
    private final MonthReleaser releaser;
    private final CompanyLookupService companyLookup;
    private final AdminActorLookupService adminActors;
    private final PayrollSettingLookup settings;
    private final MonthEndRounder rounder;
    private final PayrollWorkerMonthRepository workerMonths;
    private final Clock clock;

    PayrollMonthCloseService(PayrollMonthCloseRepository monthCloses, PayrollCreditRepository payrollCredits,
                             MonthReleaser releaser, CompanyLookupService companyLookup,
                             AdminActorLookupService adminActors, PayrollSettingLookup settings,
                             MonthEndRounder rounder, PayrollWorkerMonthRepository workerMonths, Clock clock) {
        this.monthCloses = monthCloses;
        this.payrollCredits = payrollCredits;
        this.releaser = releaser;
        this.companyLookup = companyLookup;
        this.adminActors = adminActors;
        this.settings = settings;
        this.rounder = rounder;
        this.workerMonths = workerMonths;
        this.clock = clock;
    }

    /**
     * The company's month as it stands, with its Pending and Released totals. Always answers: a month with no close
     * row yet is OPEN (no id, no times). Any month can be read, the current one too (its Pending so far).
     *
     * @throws ResourceNotFoundException when the company doesn't exist
     */
    @Transactional(readOnly = true)
    public PayrollMonthCloseView get(UUID companyId, YearMonth month) {
        requireCompanyExists(companyId);
        PayrollMonthClose close = monthCloses.findByCompanyIdAndPeriodMonth(companyId, month.atDay(1)).orElse(null);
        return view(companyId, month, close, false, 0);
    }

    /**
     * The month overview: one row per company with payable credits (PENDING or RELEASED) paid in {@code month},
     * highest Pending first (then by company id), optionally only the companies whose month is in {@code state} (OPEN
     * also matches a company with no close row). One aggregate query and its count, then one company-name lookup and
     * one admin-name lookup for the page.
     *
     * @throws ValidationException when a sort is asked for: the order is fixed
     */
    @Transactional(readOnly = true)
    public PageResponse<PayrollMonthOverviewRowView> list(YearMonth month, PayrollMonthCloseState state,
                                                          Pageable pageable) {
        if (pageable.getSort().isSorted()) {
            throw new ValidationException(OVERVIEW_SORT_REFUSED);
        }
        Pageable unsorted = pageable.isPaged() ? PageRequest.of(pageable.getPageNumber(), pageable.getPageSize())
                : Pageable.unpaged();
        Page<MonthOverviewRow> page = payrollCredits.findMonthOverview(month.atDay(1),
                state == null ? null : state.name(), unsorted);
        List<MonthOverviewRow> rows = page.getContent();

        Map<UUID, CompanySummary> companies = rows.isEmpty() ? Map.of()
                : companyLookup.getExisting(rows.stream().map(MonthOverviewRow::getCompanyId).toList());
        Set<UUID> adminIds = new HashSet<>();
        for (MonthOverviewRow row : rows) {
            if (row.getEarningsClosedAt() != null && row.getEarningsClosedByAdminId() != null) {
                adminIds.add(row.getEarningsClosedByAdminId());
            }
        }
        Map<UUID, String> names = adminIds.isEmpty() ? Map.of() : adminActors.findNames(adminIds);

        List<PayrollMonthOverviewRowView> content = rows.stream().map(row -> {
            CompanySummary company = companies.get(row.getCompanyId());
            return new PayrollMonthOverviewRowView(row.getCompanyId(),
                    company != null ? company.name() : UNKNOWN_COMPANY, PayrollMonthCloseState.valueOf(row.getState()),
                    row.getEarningsClosedAt(), actorOf(row.getEarningsClosedAt(), row.getEarningsClosedByAdminId(), names),
                    row.getFullyClosedAt(), money(row.getPendingNet()), money(row.getReleasedNet()),
                    row.getPendingCredits() == null ? 0 : Math.toIntExact(row.getPendingCredits()));
        }).toList();
        return new PageResponse<>(content, page.getNumber(), page.getSize(), page.getTotalElements(),
                page.getTotalPages(), page.isFirst(), page.isLast());
    }

    /**
     * "Release last month" for one company (spec §9.2 stage 1, "Salary workers' approved pending earnings become
     * withdrawable"): closes the month's earnings, recording {@code adminIdOrNull} as the one who released it, and makes
     * every PENDING credit paid in the month RELEASED ({@link MonthReleaser}). HELD credits (unpaid trials not decided
     * yet) stay HELD. A month already released changes nothing: {@code changed = false}, its first time and actor kept.
     *
     * @param adminIdOrNull the admin who pressed Release; {@code null} = the System
     * @throws ResourceNotFoundException when the company doesn't exist
     * @throws BusinessRuleException     when the month hasn't ended yet
     */
    @Transactional
    public PayrollMonthCloseView closeEarnings(UUID companyId, YearMonth month, UUID adminIdOrNull) {
        requireCompanyExists(companyId);
        requireMonthEnded(month);
        MonthReleaseOutcome outcome = releaser.release(companyId, month, adminIdOrNull);
        return view(companyId, month, outcome.close(), outcome.changed(), outcome.creditsReleased());
    }

    /**
     * "Release last month" for every company with credits paid in {@code month} whose month isn't released yet,
     * deleted companies included (it starts from the credits). Each company is released in a transaction of its own,
     * committed before the next one starts, so a failure is reported for that company and never undoes the others.
     * Not transactional itself; safe to repeat (a released company isn't picked again).
     *
     * @param adminIdOrNull the admin who pressed Release all; {@code null} = the System
     * @throws BusinessRuleException when the month hasn't ended yet
     */
    public MonthReleaseAllView closeEarningsForAllCompanies(YearMonth month, UUID adminIdOrNull) {
        requireMonthEnded(month);
        LocalDate periodMonth = month.atDay(1);
        int alreadyReleased = Math.toIntExact(monthCloses.countReleasedInMonth(periodMonth));
        int companiesReleased = 0;
        int creditsReleased = 0;
        List<BulkActionFailure> failures = new ArrayList<>();
        for (UUID companyId : payrollCredits.findCompaniesWithUnreleasedMonth(periodMonth)) {
            try {
                MonthReleaseOutcome outcome = releaser.releaseInNewTransaction(companyId, month, adminIdOrNull);
                if (outcome.changed() || outcome.creditsReleased() > 0) {
                    companiesReleased++;
                }
                creditsReleased += outcome.creditsReleased();
            } catch (ApplicationException e) {
                log.warn("Releasing {} failed for company {}: {}", month, companyId, e.getMessage());
                failures.add(new BulkActionFailure(companyId,
                        e.getMessage() != null ? e.getMessage() : UNEXPECTED_ERROR));
            } catch (RuntimeException e) {
                log.error("Releasing {} failed for company {}", month, companyId, e);
                failures.add(new BulkActionFailure(companyId, UNEXPECTED_ERROR));
            }
        }
        return new MonthReleaseAllView(month, companiesReleased, alreadyReleased, creditsReleased,
                List.copyOf(failures));
    }

    /**
     * Spec §9.2 stage 2, "Full close": marks a released month FULLY_CLOSED, recording {@code adminIdOrNull}. No credit
     * is changed (the release already released the month's Salary pay); after this, a credit made for one of its days
     * counts in the next month that isn't fully closed. First, in the same transaction and under the same lock, it
     * freezes every worker's month figures by rule P and posts the ROUNDING credits ({@link MonthEndRounder}; step 2c,
     * plan §18 AZ-12): the month is fully closed with its round off paid, or not at all. The checks, in this order: the
     * company exists, the month has ended, then under the month's lock: already FULLY_CLOSED answers {@code changed = false} (even before billing
     * day), a date before the month's billing day is refused, and so is a month not released yet. The close row is
     * never created here.
     *
     * @param adminIdOrNull the admin who pressed Close fully; {@code null} = the System
     * @throws ResourceNotFoundException          when the company doesn't exist
     * @throws BusinessRuleException              when the month hasn't ended, its billing day hasn't come, or it isn't
     *                                            released yet
     * @throws PayrollRateNotConfiguredException when no Billing day setting is in force today
     */
    @Transactional
    public PayrollMonthCloseView closeFully(UUID companyId, YearMonth month, UUID adminIdOrNull) {
        requireCompanyExists(companyId);
        requireMonthEnded(month);
        monthCloses.lockMonthForClose(companyId, month);
        PayrollMonthClose close = monthCloses.findByCompanyIdAndPeriodMonth(companyId, month.atDay(1))
                .map(found -> monthCloses.findByIdForUpdate(found.getId())
                        .orElseThrow(() -> new IllegalStateException(
                                "PayrollMonthClose " + found.getId() + " vanished mid-transaction")))
                .orElse(null);
        if (close != null && close.getState() == PayrollMonthCloseState.FULLY_CLOSED) {
            return view(companyId, month, close, false, 0);
        }
        requireBillingDayReached(month);
        if (close == null || close.getState() == PayrollMonthCloseState.OPEN) {
            throw new BusinessRuleException(MONTH.format(month) + " can't be fully closed yet: it hasn't been "
                    + "released. Release it first (\"Release last month\"): that closes its earnings and releases "
                    + "its Salary pay.");
        }
        Instant at = clock.instant();
        MonthEndRounder.Result rounding = rounder.freeze(close, at);
        close.closeFully(at, adminIdOrNull);
        close = monthCloses.save(close);
        log.info("Fully closed {} for company {} ({}): {} workers' figures frozen, {} ROUNDING credits", month,
                companyId, adminIdOrNull == null ? "automatic" : "by admin " + adminIdOrNull, rounding.workers(),
                rounding.roundingCredits());
        return view(companyId, month, close, true, 0);
    }

    /**
     * Sec 9.4: "last page carries TRRN and challan details" - a manual admin entry, never computed (see
     * {@link PayrollMonthClose#recordChallanDetails}'s own Javadoc). Every call replaces all three fields.
     *
     * @throws ValidationException       when none of the three is given
     * @throws ResourceNotFoundException when the month has no close row yet
     */
    @Transactional
    public PayrollMonthCloseView recordChallanDetails(UUID companyId, YearMonth yearMonth, String trrn,
                                                      String challanNumber, LocalDate challanFiledAt) {
        if (trrn == null && challanNumber == null && challanFiledAt == null) {
            throw new ValidationException("At least one of trrn/challanNumber/challanFiledAt must be given.");
        }
        PayrollMonthClose monthClose = monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No month-close record yet for this company and month."));
        monthClose.recordChallanDetails(trrn, challanNumber, challanFiledAt);
        return view(companyId, yearMonth, monthCloses.save(monthClose), false, 0);
    }

    private void requireCompanyExists(UUID companyId) {
        if (!companyLookup.exists(companyId)) {
            throw new ResourceNotFoundException("Company not found");
        }
    }

    /**
     * A month can be released or closed only once it has ended, by the application clock (IST): its days are still
     * being worked and credited until then. Plan §18 AP-7, AR-15.
     */
    private void requireMonthEnded(YearMonth month) {
        if (!LocalDate.now(clock).isAfter(month.atEndOfMonth())) {
            throw new BusinessRuleException(MONTH.format(month) + " hasn't ended yet, so it can't be released or "
                    + "closed. It can be released from " + DAY.format(month.plusMonths(1).atDay(1)) + ".");
        }
    }

    /**
     * A month can be fully closed only from its billing day (the next month's Billing day; the value in force today,
     * as the nightly job reads it): until then companies may still approve its attendance, and on billing day the
     * system approves what is left (owner, 24 Dec 2026).
     */
    private void requireBillingDayReached(YearMonth month) {
        LocalDate today = LocalDate.now(clock);
        int billingDay = settings.getNumber(PayrollSettingKey.BILLING_DAY, today).intValue();
        LocalDate billingDate = month.plusMonths(1).atDay(billingDay);
        if (today.isBefore(billingDate)) {
            throw new BusinessRuleException(MONTH.format(month) + " can't be fully closed before its billing day, "
                    + DAY.format(billingDate) + ": until then companies can still approve its attendance, and on "
                    + "billing day the system approves what is left.");
        }
    }

    /**
     * The month view: the close row (or a virtual OPEN month without one), the actors of the steps that happened, and
     * the money totals of the payable credits paid in the month, each worker's month total rounded up to the paisa
     * first (the salary sheet's rule), then added up.
     */
    private PayrollMonthCloseView view(UUID companyId, YearMonth month, PayrollMonthClose close, boolean changed,
                                       int creditsReleased) {
        BigDecimal pendingNet = ZERO_MONEY;
        BigDecimal releasedNet = ZERO_MONEY;
        long pendingCredits = 0;
        for (WorkerTotals t : payrollCredits.sumByWorker(companyId, month.atDay(1), PayrollReportService.PAYABLE)) {
            pendingNet = pendingNet.add(PayrollReportService.roundUpAtMonthEnd(t.getPendingNet()));
            releasedNet = releasedNet.add(PayrollReportService.roundUpAtMonthEnd(t.getReleasedNet()));
            pendingCredits += t.getPendingCredits() == null ? 0 : t.getPendingCredits();
        }
        if (close == null) {
            return new PayrollMonthCloseView(null, companyId, month, PayrollMonthCloseState.OPEN, null, null, null,
                    null, null, null, null, pendingNet, releasedNet, Math.toIntExact(pendingCredits), changed,
                    creditsReleased, MonthFiguresStatus.PROVISIONAL, null);
        }
        Set<UUID> adminIds = new HashSet<>();
        if (close.getEarningsClosedAt() != null && close.getEarningsClosedByAdminId() != null) {
            adminIds.add(close.getEarningsClosedByAdminId());
        }
        if (close.getFullyClosedAt() != null && close.getFullyClosedByAdminId() != null) {
            adminIds.add(close.getFullyClosedByAdminId());
        }
        Map<UUID, String> names = adminIds.isEmpty() ? Map.of() : adminActors.findNames(adminIds);
        return new PayrollMonthCloseView(close.getId(), companyId, month, close.getState(),
                close.getEarningsClosedAt(), actorOf(close.getEarningsClosedAt(), close.getEarningsClosedByAdminId(),
                names),
                close.getFullyClosedAt(), actorOf(close.getFullyClosedAt(), close.getFullyClosedByAdminId(), names),
                close.getTrrn(), close.getChallanNumber(), close.getChallanFiledAt(), pendingNet, releasedNet,
                Math.toIntExact(pendingCredits), changed, creditsReleased, MonthFiguresService.statusOf(close),
                roundingSummary(close));
    }

    /** The rounding Close fully froze (step 2c, AZ-12); {@code null} until then, and for a month closed before 2c. */
    private PayrollMonthCloseView.Rounding roundingSummary(PayrollMonthClose close) {
        if (!close.isFiguresFrozen()) {
            return null;
        }
        PayrollWorkerMonthRepository.RoundingSummary s = workerMonths.summarize(close.getId());
        if (s == null) {
            return new PayrollMonthCloseView.Rounding(0, ZERO_MONEY, 0, BigDecimal.ZERO.setScale(6));
        }
        return new PayrollMonthCloseView.Rounding(s.getWorkers() == null ? 0 : Math.toIntExact(s.getWorkers()),
                s.getRoundOff() == null ? ZERO_MONEY : s.getRoundOff().setScale(2, RoundingMode.UNNECESSARY),
                s.getCreditsPosted() == null ? 0 : Math.toIntExact(s.getCreditsPosted()),
                s.getRoundingCredits() == null ? BigDecimal.ZERO.setScale(6) : s.getRoundingCredits().setScale(6,
                        RoundingMode.UNNECESSARY));
    }

    /** Who did a step: only when it happened ({@code at} set); a step done without an admin was the System. */
    private static ActorRef actorOf(Instant at, UUID adminId, Map<UUID, String> names) {
        return at == null ? null : ActorRefs.fromAdminId(adminId, names);
    }

    /** A total the overview query already rounded per worker, shown to the paisa. */
    private static BigDecimal money(BigDecimal amount) {
        return amount == null ? ZERO_MONEY : amount.setScale(2, RoundingMode.CEILING);
    }
}
