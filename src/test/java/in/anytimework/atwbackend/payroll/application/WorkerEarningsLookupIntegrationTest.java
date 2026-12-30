package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.ReleasedChange;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.EarningLine;
import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup.Totals;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The wallet's read of one worker's pay ({@link WorkerEarningsLookup}, wallet build D2) on real credits.
 *
 * <ul>
 *   <li>Released and Pending equal the sum of the worker's pay slips over their payroll months
 *       ({@link PayrollReportService#payslip}): each month rounded across every company, then added. Held is the HELD
 *       net rounded the same way, by payroll's own {@link PayrollReportService#roundUpAtMonthEnd}. No rounding is
 *       written out here. Released still equals the pay slips once a negative correction is posted.</li>
 *   <li>FORFEITED never counts and is never listed.</li>
 *   <li>The Earnings page is newest first in its fixed order (credit date, created time, id, all descending), ignores
 *       a sort, pages, filters by payroll month and status, and names each company ("Unknown company" once the
 *       company is deleted).</li>
 *   <li>An unknown worker has zeros and no lines; a soft-deleted worker keeps both (earned pay is never withheld).</li>
 * </ul>
 *
 * <p><b>How.</b> The data comes from {@link CreditTestFixture} (October and November 2026, both fully past): one worker
 * with a Daily assignment (RELEASED at once, in both months), a Salary assignment at another company (PENDING, then
 * October released by {@link PayrollMonthCloseService#closeEarnings}), and two unpaid trials (one HELD, one forfeited).
 * Days go to payroll through the real {@link PayrollCreditIngestionService#ingestDay}, as attendance hands them over.
 * The expected order and filters are read back with plain SQL. The tests commit, and {@link CreditTestFixture#cleanUp()}
 * deletes every row a test made; a test that soft-deletes a company or a worker restores it first. A correction goes
 * through public parts only, as the wallet tests post one: the real {@link PayrollCorrectionService} (preview, then
 * post), the fixture's public {@link CreditTestFixture#request} and {@link CreditTestFixture#worked}, and the approved
 * attendance decision inserted with SQL. Two admins of this class ask for it and approve it; the clean-up deletes the
 * correction with the day's other rows, and the class deletes the two admins at the end.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkerEarningsLookupIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalDate OCT_7 = LocalDate.of(2026, 10, 7);
    private static final LocalDate OCT_8 = LocalDate.of(2026, 10, 8);
    /** A Friday. */
    private static final LocalDate OCT_9 = LocalDate.of(2026, 10, 9);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /** A Monday. */
    private static final LocalDate NOV_2 = LocalDate.of(2026, 11, 2);
    /** A Tuesday. */
    private static final LocalDate NOV_3 = LocalDate.of(2026, 11, 3);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** Odd pay, so the month's net carries fractions of a rupee and "Close fully" posts a round off. */
    private static final BigDecimal ODD_DAILY_RATE = new BigDecimal("777.77");
    /** A monthly salary well above the test minimum wage. */
    private static final BigDecimal MONTHLY_SALARY = new BigDecimal("20000.00");
    /** A Daily trial is set in paid hours. */
    private static final int TRIAL_HOURS = 4;
    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    private static final PayrollIngestionRequest.Trial UNPAID_TRIAL_UNDECIDED =
            new PayrollIngestionRequest.Trial(true, false, false);
    private static final BigDecimal ZERO_MONEY = new BigDecimal("0.00");
    private static final String NEWEST_FIRST = " ORDER BY credit_date DESC, created_at DESC, id DESC";
    private static final Pageable FIRST_PAGE = PageRequest.of(0, 20);
    private static final String CORRECTION_REASON = "Earnings lookup test: the day was shorter";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private WorkerEarningsLookup lookup;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    /** The admin who asks for a correction (the maker) and the one who approves it (the checker). */
    private UUID maker;
    private UUID checker;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        maker = newAdmin("Earnings Lookup IT Maker");
        checker = newAdmin("Earnings Lookup IT Checker");
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        try {
            if (fx != null) {
                fx.deleteMasterData();
            }
        } finally {
            for (UUID adminId : new UUID[]{maker, checker}) {
                if (adminId != null) {
                    jdbc.update("DELETE FROM admin_user WHERE id = ?", adminId);
                }
            }
        }
    }

    // ================================================================================================ totals

    /**
     * Released and Pending equal the sums of the worker's two pay slips (October has Daily and Salary pay from two
     * companies, November one of each), and Held is the live trial's HELD net rounded by payroll. The forfeited
     * trial's credit counts nowhere: with it, Held would be higher.
     */
    @Test
    void theTotals_equalThePaySlipsMonthByMonth_andHeldIsTheRoundedTrialPay() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        assertThat(payrollMonths(worker)).as("pay in two payroll months").containsExactly(OCT_1, NOV_1);

        Totals totals = lookup.totals(worker);

        assertThat(totals.released()).as("the pay slips' Released net, added")
                .isEqualTo(paySlipSum(worker, PayslipView::totalReleasedNet)).isPositive();
        assertThat(totals.pending()).as("the pay slips' Pending net (November's Salary day), added")
                .isEqualTo(paySlipSum(worker, PayslipView::totalPendingNet)).isPositive();
        assertThat(totals.held()).as("the HELD net, rounded per payroll month").isEqualTo(roundedHeldNet(worker))
                .isPositive();

        BigDecimal liveTrialNet = onlyCredit(paid.trial()).net();
        BigDecimal forfeitedNet = onlyCredit(paid.lostTrial()).net();
        assertThat(forfeitedNet).isPositive();
        assertThat(totals.held()).as("only the live trial's day")
                .isEqualTo(PayrollReportService.roundUpAtMonthEnd(liveTrialNet))
                .isLessThan(PayrollReportService.roundUpAtMonthEnd(liveTrialNet.add(forfeitedNet)));
    }

    /**
     * Payroll pays less for a day it already paid: the Daily day of 5 Oct is corrected to end at 13:00, which posts a
     * CORRECTION credit below zero, RELEASED at once. Released still equals the pay slips added up, now with the
     * correction in them, and is lower than before. Pending and Held don't move.
     */
    @Test
    void aNegativeCorrection_lowersReleased_exactlyAsThePaySlipsDo() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        Totals before = lookup.totals(worker);

        BigDecimal netChange = shortenDay(paid.daily(), creditOn(paid.daily(), OCT_5), LocalTime.of(13, 0));

        assertThat(netChange).as("a day that ended at 13:00 pays less").isNegative();
        List<CreditRow> posted = fx.credits(paid.daily().applicationId()).stream()
                .filter(credit -> "CORRECTION".equals(credit.type()))
                .toList();
        assertThat(posted).as("the correction").isNotEmpty()
                .allSatisfy(credit -> assertThat(credit.status()).isEqualTo("RELEASED"));

        Totals totals = lookup.totals(worker);

        assertThat(totals.released()).as("the pay slips' Released net, the correction included")
                .isEqualTo(paySlipSum(worker, PayslipView::totalReleasedNet))
                .isLessThan(before.released());
        assertThat(totals.pending()).as("the pay slips' Pending net")
                .isEqualTo(paySlipSum(worker, PayslipView::totalPendingNet))
                .isEqualTo(before.pending());
        assertThat(totals.held()).isEqualTo(before.held());
    }

    /**
     * Wallet slice 3: Released before and after a correction that isn't posted yet, worked out from its RELEASED changes
     * by month, is exactly what the totals show before and after it is posted (each month rounded with its change).
     */
    @Test
    void releasedWithChange_isExactlyWhatTheTotalsShowOnceTheCorrectionIsPosted() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        CreditRow day = creditOn(paid.daily(), OCT_5);
        CorrectionPreview preview = corrections.previewCorrection(CreditTestFixture.request(paid.daily(), false,
                PayrollIngestionRequest.Trial.NONE,
                CreditTestFixture.worked(day.date(), day.attendanceId(), SHIFT_START, LocalTime.of(13, 7))));
        Map<YearMonth, BigDecimal> change = new HashMap<>();
        preview.corrections().stream().filter(c -> "RELEASED".equals(c.status()))
                .forEach(c -> change.merge(c.payrollMonth(), c.netChange(), BigDecimal::add));
        assertThat(change).as("a Daily correction is released at once").isNotEmpty();

        ReleasedChange released = lookup.releasedWithChange(worker, change);

        assertThat(released.before()).isEqualTo(lookup.totals(worker).released());
        assertThat(released.after()).isLessThan(released.before());
        assertThat(lookup.releasedWithChange(worker, Map.of()).after()).as("no change").isEqualTo(released.before());
        shortenDay(paid.daily(), day, LocalTime.of(13, 7));
        assertThat(lookup.totals(worker).released()).as("Released once it is posted").isEqualTo(released.after());
    }

    /** Wallet slice 3: Released of several workers at once is each one's own total; 0.00 for an unknown id. */
    @Test
    void released_ofSeveralWorkers_isEachWorkersTotal_andZeroForAnUnknownId() {
        UUID first = aWorkerPaidEveryWay().workerId();
        UUID second = aWorkerPaidEveryWay().workerId();
        UUID unknown = UUID.randomUUID();

        Map<UUID, BigDecimal> released = lookup.released(List.of(first, second, unknown));

        assertThat(released).containsOnlyKeys(first, second, unknown);
        assertThat(released.get(first)).isEqualTo(lookup.totals(first).released()).isPositive();
        assertThat(released.get(second)).isEqualTo(lookup.totals(second).released()).isPositive();
        assertThat(released.get(unknown)).isEqualTo(ZERO_MONEY);
    }

    /**
     * "Close fully" (step 2c) posts a RELEASED ROUNDING credit per worker and company that makes the month's credits add
     * up to its rounded net. The wallet counts it like any other credit: Released still equals the pay slip, and for a
     * month fully closed at every company it is exactly the pay slip's net. Odd pay (a Daily rate of 777.77, a Salary
     * paid by the day) leaves a round off at both companies.
     */
    @Test
    void afterCloseFully_theRoundingCreditCounts_andReleasedIsThePaySlipsNet() {
        UUID worker = fx.newWorker();
        Company companyA = fx.newCompany();
        Company companyB = fx.newCompany();
        Assignment daily = fx.assign(worker, companyA, VacancyType.DAILY, ODD_DAILY_RATE, OCT_1, OCT_31, false, null,
                null, false);
        Assignment salary = fx.assign(worker, companyB, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, OCT_31, false, null,
                null, false);
        for (LocalDate date : List.of(OCT_5, OCT_6)) {
            creditWorkedDay(daily, date);
        }
        for (LocalDate date : List.of(OCT_7, OCT_8)) {
            creditWorkedDay(salary, date);
        }
        monthCloses.closeEarnings(companyA.id(), OCTOBER, null);
        monthCloses.closeEarnings(companyB.id(), OCTOBER, null);
        Totals beforeClose = lookup.totals(worker);
        assertThat(beforeClose.released()).isEqualTo(paySlipSum(worker, PayslipView::totalReleasedNet));

        monthCloses.closeFully(companyA.id(), OCTOBER, null);
        monthCloses.closeFully(companyB.id(), OCTOBER, null);

        List<Map<String, Object>> rounding = jdbc.queryForList("SELECT status, net_amount FROM payroll_credit "
                + "WHERE worker_id = ? AND credit_type = 'ROUNDING'", worker);
        assertThat(rounding).as("a round off at each company").hasSize(2)
                .allSatisfy(credit -> assertThat(credit.get("status")).isEqualTo("RELEASED"));
        Totals totals = lookup.totals(worker);
        PayslipView slip = reports.payslip(worker, OCTOBER);
        assertThat(totals.released()).as("the pay slip's Released net, the round off included")
                .isEqualTo(paySlipSum(worker, PayslipView::totalReleasedNet))
                .isEqualByComparingTo(slip.totalNet())
                .isNotEqualByComparingTo(beforeClose.released());
        assertThat(totals.pending()).isEqualTo(ZERO_MONEY);
        assertThat(totals.held()).isEqualTo(ZERO_MONEY);
        assertThat(lookup.earnings(worker, OCTOBER, Set.of("RELEASED"), FIRST_PAGE).getContent())
                .as("the Earnings page lists the round offs too")
                .filteredOn(line -> "ROUNDING".equals(line.creditType()))
                .hasSize(2);
    }

    /** A worker whose only credit was forfeited has nothing: zeros and no lines. */
    @Test
    void aWorkerWhoseOnlyCreditWasForfeited_hasZeroTotals_andNoLines() {
        Assignment a = unpaidTrial(fx.newWorker(), fx.newCompany());
        assertThat(creditUnpaidTrialDay(a, OCT_5).status()).isEqualTo("HELD");
        ingestion.forfeitHeldCredits(a.applicationId());
        assertThat(onlyCredit(a).status()).isEqualTo("FORFEITED");

        assertThat(lookup.totals(a.workerId())).isEqualTo(new Totals(ZERO_MONEY, ZERO_MONEY, ZERO_MONEY));
        Page<EarningLine> page = lookup.earnings(a.workerId(), null, null, FIRST_PAGE);
        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
    }

    /** An id no worker has: zeros kept to the paisa, and an empty page. Nothing throws. */
    @Test
    void anUnknownWorker_hasZeroTotals_andAnEmptyPage() {
        UUID unknown = UUID.randomUUID();

        Totals totals = lookup.totals(unknown);

        assertThat(totals.released()).isEqualTo(ZERO_MONEY);
        assertThat(totals.pending()).isEqualTo(ZERO_MONEY);
        assertThat(totals.held()).isEqualTo(ZERO_MONEY);
        Page<EarningLine> page = lookup.earnings(unknown, null, null, FIRST_PAGE);
        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
    }

    /**
     * A soft-deleted worker keeps their totals and lines (wallet build D4): payroll reads the credits by worker id and
     * never asks the worker module, whose filter hides a deleted worker. The deletion is made with SQL (the lookup
     * doesn't care how) and undone before the clean-up.
     */
    @Test
    void aSoftDeletedWorker_keepsTheirTotalsAndLines() {
        Assignment a = fx.assign(fx.newWorker(), fx.newCompany(), VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false,
                null, null, false);
        CreditRow credit = creditWorkedDay(a, OCT_5);
        Totals before = lookup.totals(a.workerId());
        assertThat(before.released()).isPositive();

        jdbc.update("UPDATE worker SET deleted_at = now() WHERE id = ?", a.workerId());
        try {
            assertThat(lookup.totals(a.workerId())).isEqualTo(before);
            assertThat(ids(lookup.earnings(a.workerId(), null, null, FIRST_PAGE))).containsExactly(credit.id());
        } finally {
            jdbc.update("UPDATE worker SET deleted_at = NULL WHERE id = ?", a.workerId());
        }
    }

    // ========================================================================================== earnings page

    /**
     * Every credit but the forfeited one, newest first in the fixed order (two credits share 6 Oct: the created time
     * and then the id decide), each exactly as saved with its company's name. A page of 3, an unpaged read and a
     * requested sort give the same order.
     */
    @Test
    void theEarningsPage_isNewestFirst_withoutForfeited_andEachLineIsTheSavedCredit() {
        Paid paid = aWorkerPaidEveryWay();
        UUID worker = paid.workerId();
        List<UUID> newestFirst = shownNewestFirst(worker);
        assertThat(newestFirst).as("3 Daily, 3 Salary and 1 HELD credit").hasSize(7)
                .doesNotContain(onlyCredit(paid.lostTrial()).id());

        Page<EarningLine> all = lookup.earnings(worker, null, null, FIRST_PAGE);

        assertThat(all.getTotalElements()).isEqualTo(7);
        assertThat(ids(all)).containsExactlyElementsOf(newestFirst);
        assertThat(all.getContent()).extracting(EarningLine::creditDate).as("newest day first")
                .containsExactly(NOV_3, NOV_2, OCT_8, OCT_7, OCT_6, OCT_6, OCT_5);
        assertThat(all.getContent()).extracting(EarningLine::status, EarningLine::releaseKind)
                .containsExactlyInAnyOrder(tuple("PENDING", null), tuple("RELEASED", "AT_ONCE"),
                        tuple("RELEASED", "AT_ONCE"), tuple("RELEASED", "AT_ONCE"), tuple("RELEASED", "MONTH_RELEASE"),
                        tuple("RELEASED", "MONTH_RELEASE"), tuple("HELD", null));
        assertLinesAreTheSavedCredits(all.getContent(), paid);

        Page<EarningLine> second = lookup.earnings(worker, null, null, PageRequest.of(1, 3));
        assertThat(ids(second)).containsExactlyElementsOf(newestFirst.subList(3, 6));
        assertThat(second.getTotalElements()).isEqualTo(7);
        assertThat(second.getTotalPages()).isEqualTo(3);
        assertThat(second.getNumber()).isEqualTo(1);

        assertThat(ids(lookup.earnings(worker, null, null, Pageable.unpaged()))).as("unpaged")
                .containsExactlyElementsOf(newestFirst);
        assertThat(ids(lookup.earnings(worker, null, null, PageRequest.of(0, 20, Sort.by("netAmount")))))
                .as("a sort is ignored").containsExactlyElementsOf(newestFirst);
        assertThat(ids(lookup.earnings(worker, null, Set.of(), FIRST_PAGE))).as("no status = all three")
                .containsExactlyElementsOf(newestFirst);
    }

    /**
     * The payroll month and status filters, alone and together, give the matching credits in the same order. A status
     * the page never lists (FORFEITED, or an unknown one) is refused.
     */
    @Test
    void theEarningsPage_filtersByPayrollMonthAndStatus() {
        UUID worker = aWorkerPaidEveryWay().workerId();

        assertThat(ids(lookup.earnings(worker, NOVEMBER, null, FIRST_PAGE))).as("November")
                .containsExactlyElementsOf(shownInMonthNewestFirst(worker, NOV_1)).hasSize(2);
        assertThat(ids(lookup.earnings(worker, OCTOBER, null, FIRST_PAGE))).as("October")
                .containsExactlyElementsOf(shownInMonthNewestFirst(worker, OCT_1)).hasSize(5);
        assertThat(lookup.earnings(worker, YearMonth.of(2026, 12), null, FIRST_PAGE).getContent())
                .as("a month without pay").isEmpty();

        assertThat(ids(lookup.earnings(worker, null, Set.of("PENDING"), FIRST_PAGE))).as("PENDING")
                .containsExactlyElementsOf(inStatusNewestFirst(worker, "PENDING")).hasSize(1);
        assertThat(ids(lookup.earnings(worker, null, Set.of("HELD"), FIRST_PAGE))).as("HELD")
                .containsExactlyElementsOf(inStatusNewestFirst(worker, "HELD")).hasSize(1);
        assertThat(ids(lookup.earnings(worker, null, Set.of("RELEASED"), FIRST_PAGE))).as("RELEASED")
                .containsExactlyElementsOf(inStatusNewestFirst(worker, "RELEASED")).hasSize(5);

        Page<EarningLine> octoberWaiting = lookup.earnings(worker, OCTOBER, Set.of("HELD", "PENDING"), FIRST_PAGE);
        assertThat(octoberWaiting.getContent()).as("October's Salary days were released: only the trial day waits")
                .singleElement().satisfies(line -> {
                    assertThat(line.status()).isEqualTo("HELD");
                    assertThat(line.trial()).isTrue();
                    assertThat(line.payrollMonth()).isEqualTo(OCTOBER);
                });

        assertThatThrownBy(() -> lookup.earnings(worker, null, Set.of("FORFEITED"), FIRST_PAGE))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> lookup.earnings(worker, null, Set.of("RELEASED", "PAID"), FIRST_PAGE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** Once its company is (soft-)deleted, a credit's line says "Unknown company"; the company is restored after. */
    @Test
    void aDeletedCompanysCredit_showsUnknownCompany() {
        Company company = fx.newCompany();
        Assignment a = fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null,
                null, false);
        CreditRow credit = creditWorkedDay(a, OCT_5);
        assertThat(lookup.earnings(a.workerId(), null, null, FIRST_PAGE).getContent())
                .extracting(EarningLine::companyName).containsExactly(companyName(company.id()));

        jdbc.update("UPDATE company SET deleted_at = now() WHERE id = ?", company.id());
        try {
            assertThat(lookup.earnings(a.workerId(), null, null, FIRST_PAGE).getContent()).singleElement()
                    .satisfies(line -> {
                        assertThat(line.creditId()).isEqualTo(credit.id());
                        assertThat(line.companyId()).isEqualTo(company.id());
                        assertThat(line.companyName()).isEqualTo("Unknown company");
                    });
        } finally {
            jdbc.update("UPDATE company SET deleted_at = NULL WHERE id = ?", company.id());
        }
    }

    // ============================================================================================== scenario

    /** The main worker and their four assignments. */
    private record Paid(UUID workerId, Assignment daily, Assignment salary, Assignment trial, Assignment lostTrial) {
    }

    /**
     * One worker paid every way, at two companies:
     * <ul>
     *   <li>Daily (company A): 5 and 6 Oct and 2 Nov, RELEASED at once;</li>
     *   <li>Salary (company B): 7 and 8 Oct, released with October's release, and 3 Nov, still PENDING;</li>
     *   <li>an unpaid trial (company A): 6 Oct, HELD (it shares its date with a Daily day);</li>
     *   <li>another unpaid trial (company A): 9 Oct, forfeited.</li>
     * </ul>
     */
    private Paid aWorkerPaidEveryWay() {
        UUID worker = fx.newWorker();
        Company companyA = fx.newCompany();
        Company companyB = fx.newCompany();
        Assignment daily = fx.assign(worker, companyA, VacancyType.DAILY, DAILY_RATE, OCT_1, NOV_30, false, null, null,
                false);
        Assignment salary = fx.assign(worker, companyB, VacancyType.SALARY, MONTHLY_SALARY, OCT_1, NOV_30, false, null,
                null, false);
        Assignment trial = unpaidTrial(worker, companyA);
        Assignment lostTrial = unpaidTrial(worker, companyA);

        for (LocalDate date : List.of(OCT_5, OCT_6, NOV_2)) {
            assertThat(creditWorkedDay(daily, date).status()).as("Daily pay on %s", date).isEqualTo("RELEASED");
        }
        for (LocalDate date : List.of(OCT_7, OCT_8, NOV_3)) {
            assertThat(creditWorkedDay(salary, date).status()).as("Salary pay on %s", date).isEqualTo("PENDING");
        }
        assertThat(creditUnpaidTrialDay(trial, OCT_6).status()).isEqualTo("HELD");
        assertThat(creditUnpaidTrialDay(lostTrial, OCT_9).status()).isEqualTo("HELD");

        assertThat(monthCloses.closeEarnings(companyB.id(), OCTOBER, null).creditsReleased())
                .as("October's two Salary days").isEqualTo(2);
        ingestion.forfeitHeldCredits(lostTrial.applicationId());
        assertThat(onlyCredit(lostTrial).status()).isEqualTo("FORFEITED");
        assertThat(onlyCredit(trial).status()).as("the other trial is untouched").isEqualTo("HELD");
        return new Paid(worker, daily, salary, trial, lostTrial);
    }

    /** A Daily vacancy for October with an unpaid trial of {@link #TRIAL_HOURS} hours, the worker assigned. */
    private Assignment unpaidTrial(UUID workerId, Company company) {
        return fx.assign(workerId, company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, false, null, TRIAL_HOURS,
                false);
    }

    /**
     * A full 09:00-18:00 day on {@code date}, handed to payroll the way attendance hands over a day that became final;
     * returns the day's one credit.
     */
    private CreditRow creditWorkedDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /** The same day inside an unpaid trial the worker hasn't passed yet: its credit is saved HELD. */
    private CreditRow creditUnpaidTrialDay(Assignment a, LocalDate date) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        PayrollIngestionRequest.Day day = fx.workedDay(a, date, attendanceId, SHIFT_START, SHIFT_END).day();
        assertThat(ingestion.ingestDay(CreditTestFixture.request(a, false, UNPAID_TRIAL_UNDECIDED, day)))
                .as("credits made for %s", date).isEqualTo(1);
        return creditOn(a, date);
    }

    /**
     * Payroll pays less for a day it already paid: the day is corrected to end at {@code checkOut}, through the real
     * {@link PayrollCorrectionService} (preview, then post), under a new approved decision of the day's attendance
     * row, inserted with SQL as attendance would save it. Asked for by {@link #maker} and approved by
     * {@link #checker}. Once per day (a second correction would need the first decision superseded). Returns the
     * correction's net change.
     */
    private BigDecimal shortenDay(Assignment a, CreditRow day, LocalTime checkOut) {
        PayrollIngestionRequest corrected = CreditTestFixture.request(a, false, PayrollIngestionRequest.Trial.NONE,
                CreditTestFixture.worked(day.date(), day.attendanceId(), SHIFT_START, checkOut));
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approvalId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance_approval (id, attendance_id, subject, status, requested_at, "
                        + "decided_by_admin_id, decided_at) VALUES (?, ?, 'NORMAL_DAY', 'APPROVED', now(), ?, now())",
                approvalId, day.attendanceId(), checker);
        corrections.correctDay(corrected, new CorrectionMeta(approvalId, CORRECTION_REASON, maker, checker, false,
                preview.fingerprint()));
        return preview.netChange();
    }

    /** A new active admin, saved straight through the repository as the credit fixture saves its own. */
    private UUID newAdmin(String fullName) {
        String username = "earnings-it-" + UUID.randomUUID().toString().substring(0, 8);
        return adminUsers.save(new AdminUser(username, username + "@example.com",
                passwordEncoder.encode("Whatever@123"), fullName, null, true, false)).getId();
    }

    /** The assignment's one credit on {@code date}, read back from the database. */
    private CreditRow creditOn(Assignment a, LocalDate date) {
        List<CreditRow> found = fx.credits(a.applicationId()).stream().filter(c -> c.date().equals(date)).toList();
        assertThat(found).as("one credit on %s", date).hasSize(1);
        return found.get(0);
    }

    /** The assignment's only credit. */
    private CreditRow onlyCredit(Assignment a) {
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(1);
        return credits.get(0);
    }

    // =============================================================================================== expected

    /** The payroll months the worker has any credit in, oldest first (as their 1st day). */
    private List<LocalDate> payrollMonths(UUID workerId) {
        return jdbc.queryForList("SELECT DISTINCT payroll_month FROM payroll_credit WHERE worker_id = ? "
                + "ORDER BY payroll_month", LocalDate.class, workerId);
    }

    /** One pay slip figure, added up over the worker's payroll months. */
    private BigDecimal paySlipSum(UUID workerId, Function<PayslipView, BigDecimal> figure) {
        BigDecimal sum = ZERO_MONEY;
        for (LocalDate month : payrollMonths(workerId)) {
            sum = sum.add(figure.apply(reports.payslip(workerId, YearMonth.from(month))));
        }
        return sum;
    }

    /** The worker's HELD net, each payroll month rounded by payroll's own month rounding, then added. */
    private BigDecimal roundedHeldNet(UUID workerId) {
        List<BigDecimal> months = jdbc.queryForList("SELECT SUM(net_amount) FROM payroll_credit "
                + "WHERE worker_id = ? AND status = 'HELD' GROUP BY payroll_month", BigDecimal.class, workerId);
        return months.stream().map(PayrollReportService::roundUpAtMonthEnd).reduce(ZERO_MONEY, BigDecimal::add);
    }

    /** The ids of the credits the page shows (every status but FORFEITED), in its documented order. */
    private List<UUID> shownNewestFirst(UUID workerId) {
        return jdbc.queryForList("SELECT id FROM payroll_credit WHERE worker_id = ? AND status <> 'FORFEITED'"
                + NEWEST_FIRST, UUID.class, workerId);
    }

    /** The same, only the credits paid in one payroll month (its 1st day). */
    private List<UUID> shownInMonthNewestFirst(UUID workerId, LocalDate payrollMonth) {
        return jdbc.queryForList("SELECT id FROM payroll_credit WHERE worker_id = ? AND status <> 'FORFEITED' "
                + "AND payroll_month = ?" + NEWEST_FIRST, UUID.class, workerId, payrollMonth);
    }

    /** The same, only the credits in one status. */
    private List<UUID> inStatusNewestFirst(UUID workerId, String status) {
        return jdbc.queryForList("SELECT id FROM payroll_credit WHERE worker_id = ? AND status = ?" + NEWEST_FIRST,
                UUID.class, workerId, status);
    }

    private String companyName(UUID companyId) {
        return jdbc.queryForObject("SELECT name FROM company WHERE id = ?", String.class, companyId);
    }

    /** Each line is its saved credit, field by field, with the company of the credit's assignment and its name. */
    private void assertLinesAreTheSavedCredits(List<EarningLine> lines, Paid paid) {
        Map<UUID, CreditRow> saved = new HashMap<>();
        Map<UUID, UUID> companyOf = new HashMap<>();
        for (Assignment a : List.of(paid.daily(), paid.salary(), paid.trial(), paid.lostTrial())) {
            for (CreditRow row : fx.credits(a.applicationId())) {
                saved.put(row.id(), row);
                companyOf.put(row.id(), a.companyId());
            }
        }
        assertThat(lines).allSatisfy(line -> {
            CreditRow row = saved.get(line.creditId());
            assertThat(row).as("a credit of the worker's assignments").isNotNull();
            assertThat(line.creditDate()).isEqualTo(row.date());
            assertThat(line.payrollMonth()).isEqualTo(YearMonth.from(row.payrollMonth()));
            assertThat(line.companyId()).isEqualTo(companyOf.get(row.id()));
            assertThat(line.companyName()).isEqualTo(companyName(line.companyId()));
            assertThat(line.creditType()).isEqualTo(row.type());
            assertThat(line.status()).isEqualTo(row.status());
            assertThat(line.netAmount()).as("the stored 6 decimals").isEqualTo(row.net());
            assertThat(line.releasedAt()).isEqualTo(row.releasedAt() != null ? row.releasedAt().toInstant() : null);
            assertThat(line.releaseKind()).isEqualTo(row.releaseKind());
            assertThat(line.trial()).isEqualTo(row.trial());
        });
    }

    private static List<UUID> ids(Page<EarningLine> page) {
        return page.getContent().stream().map(EarningLine::creditId).toList();
    }
}
