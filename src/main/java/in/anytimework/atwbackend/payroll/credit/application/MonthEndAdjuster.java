package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentResult;
import in.anytimework.atwbackend.payroll.application.lookup.MonthEndAdjustmentTrigger;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFacts;
import in.anytimework.atwbackend.payroll.application.lookup.SalaryMonthFactsSource;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarning;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditEarningRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollExitReleaseRepository;
import in.anytimework.atwbackend.payroll.domain.ReadCommittedGuard;
import in.anytimework.atwbackend.payroll.engine.PayDestination;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDays;
import in.anytimework.atwbackend.payroll.settings.domain.MonthDaysMode;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Posts a Salary month's month-end adjustment (payroll redesign step 2b, plan §18 AU; behind
 * {@code PayrollCreditIngestionService#postMonthEndAdjustment}): in Fixed Month days mode an unpaid absence costs
 * salary ÷ N, while its Salary day credits cut it at salary ÷ days in month, and one MONTH_END_ADJUSTMENT credit per
 * change carries the difference.
 *
 * <p><b>Target minus posted</b> (rules R3, R13). Each call works the month's figure out from scratch, from the salary,
 * the Month days and the month's facts ({@link MonthEndAdjustmentCalculator}), and posts only what differs from what the
 * month's earlier adjustments already posted (not forfeited). So a repeat posts nothing, and a later change (a
 * correction, an EL draw, a late day) posts exactly its difference. Calendar mode works out to 0: with nothing posted
 * for the month it answers NO_CHANGE before reading the facts or running the safety check (the walk crosses every
 * Salary month end, so Calendar mode, production's setting, can never be refused); otherwise it reverses what was
 * posted. A saved credit is never edited.</p>
 *
 * <p><b>Why the facts are read after the lock.</b> Everything is read under the assignment's payroll advisory lock, the
 * one every payroll writer of the assignment takes: its credits by one query, then the facts through attendance's
 * callback. Two checks of one month (a correction's event and the walk, say) can't both work from the same posted
 * total, and a correction that committed while this one waited for the lock is in the facts, so a stale target is never
 * posted last. A READ COMMITTED transaction is required for that (each statement sees what committed before it), and
 * the caller's transaction must not have read this assignment's credits earlier (JPA would hand back those instances as
 * they were then; attendance opens a new transaction for each check). The adjustment's number
 * ({@code adjustment_seq}, unique per assignment and work month) is the database's stop if two writers ever missed each
 * other.</p>
 *
 * <p><b>Locks</b>, in the global order ({@link PayrollCreditService}'s Javadoc): the assignment lock, then the exit
 * marker, then the shared lock(s) of the month the credit is paid in, picked by the correction rule (the work month
 * while it isn't released, else the first later month that isn't; R8). No running-total or deduction lock: the
 * adjustment carries no statutory and takes no deduction (interim, R10).</p>
 *
 * <p><b>Money state</b> (R9): HELD when one of the month's Salary day credits is HELD (an undecided unpaid trial; the
 * release and forfeit of HELD credits have no type filter, so it goes with them), else PENDING, or RELEASED at the exit
 * when the worker's exit marker covers the credit's date. The month-net check runs last, as after every posting.</p>
 */
@Service
class MonthEndAdjuster {

    private static final Logger log = LoggerFactory.getLogger(MonthEndAdjuster.class);

    private static final DateTimeFormatter MONTH_NAME = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    /** How the safety check's refusal names a day (R12). */
    private static final DateTimeFormatter DAY_NAME = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /**
     * "Latest" among the month's Salary day credits (R5): the greatest credit date, then the one made last, then the
     * greatest id in PostgreSQL's uuid order (the order of its lower-case text), so every read picks the same one.
     */
    private static final Comparator<PayrollCredit> LATEST = Comparator.comparing(PayrollCredit::getCreditDate)
            .thenComparing(PayrollCredit::getCreatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(c -> c.getId().toString());

    private final PayrollCreditRepository credits;
    private final PayrollCreditEarningRepository earnings;
    private final PayrollExitReleaseRepository exitReleases;
    private final PayrollMonths payrollMonths;
    private final MonthNetCheck monthNetCheck;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final Clock clock;

    MonthEndAdjuster(PayrollCreditRepository credits, PayrollCreditEarningRepository earnings,
                     PayrollExitReleaseRepository exitReleases, PayrollMonths payrollMonths,
                     MonthNetCheck monthNetCheck, ObjectMapper objectMapper, EntityManager entityManager,
                     Clock clock) {
        this.credits = credits;
        this.earnings = earnings;
        this.exitReleases = exitReleases;
        this.payrollMonths = payrollMonths;
        this.monthNetCheck = monthNetCheck;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /**
     * Posts what the month's adjustment still owes (see the class Javadoc), in the caller's transaction.
     *
     * @param assignmentId the Salary assignment
     * @param workMonth    the month adjusted
     * @param trigger      what asked for the check (saved in the snapshot)
     * @param source       reads the month's facts; called at most once, after the assignment lock
     * @return NOT_APPLICABLE (no Salary day credit that isn't forfeited), NO_CHANGE (a Calendar month with nothing
     *         posted, whose facts are never read, or a figure already posted), or POSTED with the new credit
     * @throws BusinessRuleException    when a day the facts count as an unpaid absence still has a paying Salary day
     *                                  (R12), or a saved snapshot the figure needs can't be used; nothing is saved
     * @throws IllegalStateException    inside a REPEATABLE READ or SERIALIZABLE transaction, before any lock
     * @throws IllegalArgumentException when the facts read are for another month
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public MonthEndAdjustmentResult post(UUID assignmentId, YearMonth workMonth, MonthEndAdjustmentTrigger trigger,
                                         SalaryMonthFactsSource source) {
        Objects.requireNonNull(assignmentId, "vacancyApplicationId");
        Objects.requireNonNull(workMonth, "workMonth");
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(source, "facts");

        // 1. An active transaction (the annotation) that is READ COMMITTED: the reads below must see what committed
        // while this call waited for the lock.
        ReadCommittedGuard.requireAtMostReadCommitted("The month-end adjustment");

        // 2. The assignment's payroll lock, first (the lock order).
        credits.lockAssignment(PayrollCreditService.lockKey(assignmentId));

        // 3. The month's credits, every type and status, in one query.
        List<PayrollCredit> monthCredits = credits.findCreditsOfMonth(assignmentId, workMonth.atDay(1),
                workMonth.atEndOfMonth());

        // 4. The month's Salary day credits (R5): nothing to adjust without one.
        List<PayrollCredit> salaryDays = monthCredits.stream()
                .filter(c -> c.getCreditType() == CreditType.SALARY_DAY)
                .filter(c -> c.getStatus() != PayrollCreditStatus.FORFEITED)
                .toList();
        if (salaryDays.isEmpty()) {
            log.debug("Assignment {} has no Salary day credit in {}: no month-end adjustment", assignmentId, workMonth);
            return MonthEndAdjustmentResult.notApplicable();
        }

        // 5. The latest Salary day credit: its snapshot gives the Month days (M) and, for a month without an adjustment
        // yet, the salary.
        PayrollCredit latest = salaryDays.stream().max(LATEST).orElseThrow();
        CreditSnapshot latestSnapshot = salaryDaySnapshot(latest, workMonth);
        int daysInMonth = workMonth.lengthOfMonth();
        Integer fixedDays = fixedDays(latestSnapshot.monthDays(), latest, workMonth);
        int absenceDivisor = fixedDays == null ? daysInMonth : fixedDays;

        // 7 (first half, needed before the facts). The month's earlier adjustments and what they posted.
        List<PayrollCredit> adjustments = monthCredits.stream().filter(PayrollCredit::isMonthEndAdjustment).toList();
        BigDecimal postedBefore = money(adjustments.stream()
                .filter(c -> c.getStatus() != PayrollCreditStatus.FORFEITED)
                .map(PayrollCredit::getGrossAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add));

        // Calendar mode (the default, and production until the CA answers): the formula's adjustment is always 0, so a
        // month with nothing posted needs no facts, no safety check and no row. The walk crosses every Salary month end,
        // so this keeps Calendar mode free of any new refusal. Only a Calendar month that still holds an earlier
        // adjustment goes on, to reverse it (Month days changes only on the 1st, so that needs a missing setting).
        if (fixedDays == null && postedBefore.signum() == 0) {
            log.debug("Assignment {} is on Calendar Month days in {}: no month-end adjustment", assignmentId,
                    workMonth);
            return MonthEndAdjustmentResult.noChange();
        }

        // 6. The facts, read only now, under the lock.
        SalaryMonthFacts facts = Objects.requireNonNull(source.read(), "The month's facts");
        if (!facts.workMonth().equals(workMonth)) {
            throw new IllegalArgumentException("The facts read are for " + facts.workMonth() + ", not " + workMonth);
        }

        // 7 (second half). The salary pinned by the month's first adjustment.
        PayrollCredit firstAdjustment = adjustments.stream()
                .min(Comparator.comparing(PayrollCredit::getAdjustmentSeq,
                        Comparator.nullsLast(Comparator.<Integer>naturalOrder())))
                .orElse(null);
        BigDecimal salary;
        String salarySource;
        UUID salaryCreditId;
        if (firstAdjustment == null) {
            salary = payRate(latestSnapshot, latest, workMonth);
            salarySource = MonthEndAdjustmentSnapshot.LATEST_SALARY_DAY;
            salaryCreditId = latest.getId();
        } else {
            salary = pinnedSalary(firstAdjustment, workMonth);
            salarySource = MonthEndAdjustmentSnapshot.FIRST_ADJUSTMENT;
            salaryCreditId = firstAdjustment.getId();
        }

        // 8. What the month's Salary days paid to the wallet from the salary (R6): their lines and their corrections'.
        Set<UUID> salaryDayIds = salaryDays.stream().map(PayrollCredit::getId).collect(Collectors.toSet());
        List<PayrollCredit> salaryDayCorrections = monthCredits.stream()
                .filter(PayrollCredit::isCorrection)
                .filter(c -> c.getStatus() != PayrollCreditStatus.FORFEITED)
                .filter(c -> salaryDayIds.contains(c.getCorrectsCreditId()))
                .toList();
        List<UUID> paidCreditIds = new ArrayList<>(salaryDayIds);
        salaryDayCorrections.forEach(c -> paidCreditIds.add(c.getId()));
        BigDecimal paidSalary = money(earnings.findByPayrollCreditIdIn(paidCreditIds).stream()
                .filter(l -> l.getGoesTo() == PayDestination.WALLET && l.getSection() == PaySection.PAY_RATE_BREAKUP)
                .map(PayrollCreditEarning::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .max(BigDecimal.ZERO));

        // 9. The safety check (R12): an unpaid absence that payroll still pays would be cut twice.
        refuseUnpaidDaysStillPaid(assignmentId, workMonth, facts, salaryDays, salaryDayCorrections);

        // 10. The month's figure, and what is left to post.
        MonthEndAdjustmentCalculator.Result result = MonthEndAdjustmentCalculator.calculate(
                new MonthEndAdjustmentCalculator.Input(salary, daysInMonth, absenceDivisor, facts.employedDays(),
                        facts.unpaidAbsenceDates().size(), facts.paidLeaveDates().size(), paidSalary, postedBefore));
        if (result.difference().signum() == 0) {
            log.debug("Month-end adjustment of assignment {} for {} ({}): nothing changed (target {})", assignmentId,
                    workMonth, trigger, result.target());
            return MonthEndAdjustmentResult.noChange();
        }

        // 11. The money state (R9), then the month it is paid in (R8), in the lock order: the marker (read under the
        // assignment lock, the only lock it is written under) before the month's shared lock. A HELD row ignores the
        // marker, so it isn't read for one.
        boolean held = salaryDays.stream().anyMatch(c -> c.getStatus() == PayrollCreditStatus.HELD);
        boolean exitReleased = !held && exitReleased(assignmentId, facts.lastDay());
        YearMonth payrollMonth = payrollMonths.lockUnreleasedMonth(latest.getCompanyId(), workMonth);

        // 12. The next number of the month (any status counts: a number is never used twice).
        int adjustmentSeq = adjustments.stream()
                .map(PayrollCredit::getAdjustmentSeq)
                .filter(Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0) + 1;

        // 13. The credit and its one line.
        String snapshot = new MonthEndAdjustmentSnapshot(MonthEndAdjustmentSnapshot.KIND, workMonth, trigger.name(),
                salary, salarySource, salaryCreditId, daysInMonth, fixedDays, absenceDivisor, facts.firstDay(),
                facts.lastDay(), facts.employedDays(), facts.unpaidAbsenceDates(), facts.paidLeaveDates(),
                facts.waitingDates(), paidSalary, result.formulaAdjustment(), result.floorApplied(), result.target(),
                postedBefore, result.difference()).toJson(objectMapper);
        PayrollCredit credit = credits.save(PayrollCredit.monthEndAdjustment(latest, facts.lastDay(), payrollMonth,
                result.difference(), snapshot, held, exitReleased, clock.instant(), adjustmentSeq));
        earnings.save(PayrollCreditEarning.monthEndAdjustment(credit.getId(), result.difference()));

        // 14. The payroll month's net (AS-62), the last step, after every lock.
        monthNetCheck.checkPosted(List.of(credit));

        // 15.
        log.info("Posted the month-end adjustment of assignment {} for {} ({}): {} (credit {}, number {}, {} in {})",
                assignmentId, workMonth, trigger, result.difference(), credit.getId(), adjustmentSeq,
                credit.getStatus(), payrollMonth);
        return MonthEndAdjustmentResult.posted(credit.getId(), result.difference());
    }

    /**
     * The latest Salary day credit's snapshot, as saved ({@link CreditSnapshot}, the one every original credit saves).
     *
     * @throws BusinessRuleException when it can't be read
     */
    private CreditSnapshot salaryDaySnapshot(PayrollCredit latest, YearMonth workMonth) {
        CreditSnapshot snapshot;
        try {
            snapshot = objectMapper.readValue(latest.getSettingsSnapshot(), CreditSnapshot.class);
        } catch (JacksonException e) {
            log.error("Salary day credit {} has a snapshot that can't be read, so the month-end adjustment of {} can't"
                    + " be worked out", latest.getId(), workMonth, e);
            throw unusableSnapshot(workMonth, latest);
        }
        if (snapshot == null) {
            log.error("Salary day credit {} has an empty snapshot, so the month-end adjustment of {} can't be worked"
                    + " out", latest.getId(), workMonth);
            throw unusableSnapshot(workMonth, latest);
        }
        return snapshot;
    }

    /**
     * N when the Month days saved with the latest Salary day credit is Fixed, else {@code null} (Calendar, or none
     * saved: R5).
     *
     * @throws BusinessRuleException when it is Fixed without a number of days above 0
     */
    private static Integer fixedDays(MonthDays monthDays, PayrollCredit latest, YearMonth workMonth) {
        if (monthDays == null || monthDays.mode() != MonthDaysMode.FIXED) {
            return null;
        }
        if (monthDays.days() == null || monthDays.days() < 1) {
            log.error("Salary day credit {} saved Fixed Month days without a number of days ({}), so the month-end"
                    + " adjustment of {} can't be worked out", latest.getId(), monthDays.days(), workMonth);
            throw unusableSnapshot(workMonth, latest);
        }
        return monthDays.days();
    }

    /**
     * The salary saved with the latest Salary day credit (its pay rate: the monthly salary), for a month without an
     * adjustment yet.
     *
     * @throws BusinessRuleException when it saved none, or one below 0
     */
    private static BigDecimal payRate(CreditSnapshot snapshot, PayrollCredit latest, YearMonth workMonth) {
        BigDecimal payRate = snapshot.facts() == null ? null : snapshot.facts().payRate();
        if (payRate == null || payRate.signum() < 0) {
            log.error("Salary day credit {} saved no usable pay rate ({}), so the month-end adjustment of {} can't be"
                    + " worked out", latest.getId(), payRate, workMonth);
            throw unusableSnapshot(workMonth, latest);
        }
        return payRate;
    }

    /**
     * The salary pinned by the month's first adjustment (R5: corrections fix facts, never prices).
     *
     * @throws BusinessRuleException when its snapshot can't be read or has no salary
     */
    private BigDecimal pinnedSalary(PayrollCredit firstAdjustment, YearMonth workMonth) {
        MonthEndAdjustmentSnapshot snapshot;
        try {
            snapshot = MonthEndAdjustmentSnapshot.fromJson(objectMapper, firstAdjustment.getSettingsSnapshot());
        } catch (JacksonException e) {
            log.error("Month-end adjustment credit {} has a snapshot that can't be read, so the month-end adjustment of"
                    + " {} can't be worked out again", firstAdjustment.getId(), workMonth, e);
            throw unusableSnapshot(workMonth, firstAdjustment);
        }
        if (snapshot == null || snapshot.salary() == null || snapshot.salary().signum() < 0) {
            log.error("Month-end adjustment credit {} saved no usable salary, so the month-end adjustment of {} can't"
                    + " be worked out again", firstAdjustment.getId(), workMonth);
            throw unusableSnapshot(workMonth, firstAdjustment);
        }
        return snapshot.salary();
    }

    /**
     * Refuses the posting when a day the facts count as an unpaid absence still has a paying Salary day (R12): the
     * gross of its Salary day credit (not forfeited) plus that credit's corrections (not forfeited) is above 0. The
     * adjustment would cut that day at salary ÷ N while its Salary day still pays it. The credited-day lock and the
     * corrections posted in the approval's own transaction keep attendance and payroll in step, so this should never
     * happen; it stops a bug from compounding.
     */
    private static void refuseUnpaidDaysStillPaid(UUID assignmentId, YearMonth workMonth, SalaryMonthFacts facts,
                                                  List<PayrollCredit> salaryDays,
                                                  List<PayrollCredit> salaryDayCorrections) {
        if (facts.unpaidAbsenceDates().isEmpty()) {
            return;
        }
        Set<LocalDate> unpaid = new HashSet<>(facts.unpaidAbsenceDates());
        Map<LocalDate, BigDecimal> paidByDate = new TreeMap<>();
        // A correction keeps the date of the credit it corrects.
        for (List<PayrollCredit> group : List.of(salaryDays, salaryDayCorrections)) {
            for (PayrollCredit credit : group) {
                if (unpaid.contains(credit.getCreditDate())) {
                    paidByDate.merge(credit.getCreditDate(), credit.getGrossAmount(), BigDecimal::add);
                }
            }
        }
        List<LocalDate> stillPaid = paidByDate.entrySet().stream()
                .filter(e -> e.getValue().signum() > 0)
                .map(Map.Entry::getKey)
                .toList();
        if (stillPaid.isEmpty()) {
            return;
        }
        log.error("Refused the month-end adjustment of assignment {} for {}: attendance counts {} as unpaid absences,"
                + " but their Salary days still pay", assignmentId, workMonth, stillPaid);
        boolean one = stillPaid.size() == 1;
        throw new BusinessRuleException("The month-end adjustment for " + MONTH_NAME.format(workMonth)
                + " can't be worked out: attendance says "
                + stillPaid.stream().map(DAY_NAME::format).collect(Collectors.joining(", "))
                + (one ? " was an unpaid absence" : " were unpaid absences")
                + ", but payroll still pays a Salary day for " + (one ? "it" : "them") + ". Correct the day first.");
    }

    /**
     * Whether the worker's exit marker covers the date, read as the corrections read it under the lock: refreshed, in
     * case this transaction loaded the marker before the lock.
     */
    private boolean exitReleased(UUID assignmentId, LocalDate date) {
        return exitReleases.findByVacancyApplicationId(assignmentId).map(marker -> {
            entityManager.refresh(marker);
            return marker.coversDay(date);
        }).orElse(false);
    }

    /** The refusal for a saved snapshot the month's figure can't be worked out from. */
    private static BusinessRuleException unusableSnapshot(YearMonth workMonth, PayrollCredit credit) {
        return new BusinessRuleException("The month-end adjustment for " + MONTH_NAME.format(workMonth) + " can't be"
                + " worked out: the " + PayrollCreditService.label(credit.getCreditType()) + " credit of "
                + PayText.date(credit.getCreditDate()) + " didn't save a usable salary or Month days. Nothing was"
                + " posted.");
    }

    private static BigDecimal money(BigDecimal amount) {
        return amount.setScale(6, RoundingMode.HALF_UP);
    }
}
