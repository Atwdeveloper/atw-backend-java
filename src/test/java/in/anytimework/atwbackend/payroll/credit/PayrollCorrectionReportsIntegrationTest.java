package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.EcrEsicRowView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollReportService;
import in.anytimework.atwbackend.payroll.application.PayslipView;
import in.anytimework.atwbackend.payroll.application.SalarySheetRowView;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrection;
import in.anytimework.atwbackend.payroll.application.lookup.PostedCorrectionCredit;
import in.anytimework.atwbackend.payroll.credit.CorrectionPostings.Credited;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Company;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCorrectionRowView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditDetailView;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.EarningLineKind;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.StatutoryLineKind;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.REASON;
import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.absentOn;
import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.correctedTo;
import static in.anytimework.atwbackend.payroll.credit.CorrectionPostings.monthFigure;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.sum;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * How step 2a-2 reads posted corrections back (brief §6.2 items 3 to 8), end to end on the local {@code atw_test}
 * Postgres: what attendance reads for its approvals ({@code findPosted}, plan §18 AS-58), the credit detail's chain
 * (AS-65), the corrections list (AS-65), the pay slip's Corrections block and "to recover" (AS-10, AS-65), the salary
 * sheet's day count (AS-64) and the ECR/ESIC file's wages.
 *
 * <p>The usual day: a Daily ₹1,000 worker with overtime allowed works 5 Oct to 20:00 with 2 hours of approved overtime
 * (a DAY and an OVERTIME credit) and 6 Oct only the morning. 5 Oct is corrected to a morning with no overtime (two
 * negative corrections under one header, with attendance's text of the change), 6 Oct to a whole day (one positive
 * correction). Daily corrections are RELEASED at once (Q1), so the negative ones are money to recover.</p>
 *
 * <p>Every expected amount is read from the saved credits, never hardcoded, and a report figure is that sum rounded the
 * way reports round a month ({@link CorrectionPostings#monthFigure}). The data comes from {@link CreditTestFixture}
 * (October 2026, a fully past month) through {@link CorrectionPostings}; every test uses companies of its own, so a
 * company's report holds only the test's worker. Not {@code @Transactional}: the services commit, and
 * {@link CreditTestFixture#cleanUp()} deletes the test's rows. The query count of {@code findPosted} is proven on its
 * repository calls by {@code PayrollCorrectionFindPostedTest}: this repository has no statement counter.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PayrollCorrectionReportsIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final YearMonth NOVEMBER = YearMonth.of(2026, 11);
    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    /** A Monday (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final LocalTime ONE_PM = LocalTime.of(13, 0);
    private static final LocalTime THREE_PM = LocalTime.of(15, 0);
    private static final LocalTime EIGHT_PM = LocalTime.of(20, 0);
    private static final BigDecimal DAILY_RATE = new BigDecimal("1000.00");
    /** Attendance's text of the change to 5 Oct (plan §18 AS-61), with the spaces a form may leave around it. */
    private static final String MORNING_SUMMARY = "Check-out 20:00 → 13:00; overtime 120 → 0 min";
    /** The admins {@link CreditTestFixture} creates: the maker and the checker of every correction here. */
    private static final String MAKER_NAME = "Credit IT Actor";
    private static final String CHECKER_NAME = "Credit IT Checker";

    @Autowired
    private ApplicationContext context;
    @Autowired
    private PayrollCorrectionService corrections;
    @Autowired
    private PayrollCreditQueryService creditQueries;
    @Autowired
    private PayrollReportService reports;
    @Autowired
    private PayrollMonthCloseService monthCloses;
    @Autowired
    private JdbcTemplate jdbc;

    private CreditTestFixture fx;
    private CorrectionPostings postings;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
        postings = new CorrectionPostings(fx, context);
    }

    @AfterEach
    void deleteTheTestsOwnRows() {
        fx.cleanUp();
    }

    @AfterAll
    void deleteMasterData() {
        if (fx != null) {
            fx.deleteMasterData();
        }
    }

    // ============================================================================================== findPosted

    /**
     * AS-58: attendance reads back what each of its approvals posted. Each approval with a posting gets its header (when,
     * who approved, attendance's text of the change, trimmed), its credits with the type each corrects, their sums,
     * and whether each is to recover; repeats and nulls are ignored, and an approval with no posting is left out.
     */
    @Test
    void findPosted_readsBackEachApprovalsHeaderCreditsSumsAndWhatIsToRecover() {
        UsualDay usual = usualDay(fx.newCompany());

        Map<UUID, PostedCorrection> posted = corrections.findPosted(Arrays.asList(usual.morningApproval(), null,
                UUID.randomUUID(), usual.wholeDayApproval(), usual.morningApproval()));

        assertThat(posted).containsOnlyKeys(usual.morningApproval(), usual.wholeDayApproval());

        PostedCorrection morning = posted.get(usual.morningApproval());
        assertThat(morning.payrollCorrectionId()).isEqualTo(usual.morning().payrollCorrectionId());
        assertThat(morning.attendanceApprovalId()).isEqualTo(usual.morningApproval());
        assertThat(morning.postedAt()).isEqualTo(headerCreatedAt(usual.morning().payrollCorrectionId()));
        assertThat(morning.selfApproved()).isFalse();
        assertThat(morning.changeSummary()).isEqualTo(MORNING_SUMMARY);
        assertThat(morning.credits()).extracting(PostedCorrectionCredit::creditId)
                .containsExactlyInAnyOrder(usual.dayFix().id(), usual.overtimeFix().id());
        assertPosted(morning, usual.dayFix(), usual.day5().ofType("DAY").id(), "DAY", true);
        assertPosted(morning, usual.overtimeFix(), usual.day5().ofType("OVERTIME").id(), "OVERTIME", true);
        assertThat(morning.grossChange()).isEqualByComparingTo(usual.dayFix().gross().add(usual.overtimeFix().gross()));
        assertThat(morning.netChange()).isEqualByComparingTo(usual.dayFix().net().add(usual.overtimeFix().net()));

        PostedCorrection wholeDay = posted.get(usual.wholeDayApproval());
        assertThat(wholeDay.payrollCorrectionId()).isEqualTo(usual.wholeDay().payrollCorrectionId());
        assertThat(wholeDay.changeSummary()).isNull();
        assertThat(wholeDay.credits()).singleElement().extracting(PostedCorrectionCredit::creditId)
                .isEqualTo(usual.wholeDayFix().id());
        assertPosted(wholeDay, usual.wholeDayFix(), usual.day6().only().id(), "DAY", false);
        assertThat(wholeDay.grossChange()).isEqualByComparingTo(usual.wholeDayFix().gross()).isPositive();
        assertThat(wholeDay.netChange()).isEqualByComparingTo(usual.wholeDayFix().net());
    }

    // ========================================================================================= the credit detail

    /**
     * AS-65: an original lists its corrections, oldest first, each with its header and whether it is to recover; a
     * correction shows its header (why, what changed, the maker and checker by name, when) and the credit it corrects.
     * An original's lines are COMPONENT earnings and CALCULATED statutory lines; a correction's are ARREARS and
     * CORRECTION lines. A self-approved correction names the same admin as maker and checker.
     */
    @Test
    void theCreditDetail_linksAnOriginalAndItsCorrectionsBothWays_withTheirLineKinds() {
        Assignment a = daily(fx.newCompany(), false);
        Credited day = postings.credit(a, OCT_6, ONE_PM);
        CreditRow original = day.only();
        CorrectionResult longer = postings.post(correctedTo(a, day, SHIFT_END), "Check-out 13:00 → 18:00", false);
        CorrectionResult shorter = postings.post(correctedTo(a, day, THREE_PM), "Check-out 18:00 → 15:00", true);
        CreditRow raise = postings.correctionOf(a, longer, original.id()).credit();
        CreditRow cut = postings.correctionOf(a, shorter, original.id()).credit();

        PayrollCreditDetailView ofOriginal = creditQueries.get(original.id());

        assertThat(ofOriginal.payrollCorrectionId()).isNull();
        assertThat(ofOriginal.toRecover()).isFalse();
        assertThat(ofOriginal.correction()).isNull();
        assertThat(ofOriginal.original()).isNull();
        assertThat(ofOriginal.corrections()).extracting(PayrollCreditDetailView.CorrectionCredit::id)
                .as("oldest first").containsExactly(raise.id(), cut.id());
        PayrollCreditDetailView.CorrectionCredit first = ofOriginal.corrections().get(0);
        assertThat(first.payrollCorrectionId()).isEqualTo(longer.payrollCorrectionId());
        assertThat(first.payrollMonth()).isEqualTo(OCTOBER);
        assertThat(first.status()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(first.grossAmount()).isEqualByComparingTo(raise.gross()).isPositive();
        assertThat(first.netAmount()).isEqualByComparingTo(raise.net());
        assertThat(first.toRecover()).as("it pays more").isFalse();
        PayrollCreditDetailView.CorrectionCredit second = ofOriginal.corrections().get(1);
        assertThat(second.payrollCorrectionId()).isEqualTo(shorter.payrollCorrectionId());
        assertThat(second.netAmount()).isEqualByComparingTo(cut.net()).isNegative();
        assertThat(second.toRecover()).as("RELEASED and taking money back").isTrue();
        assertThat(second.createdAt()).isAfterOrEqualTo(first.createdAt());
        assertThat(ofOriginal.earnings()).isNotEmpty().extracting(PayrollCreditDetailView.EarningLine::lineKind)
                .containsOnly(EarningLineKind.COMPONENT);
        assertThat(ofOriginal.statutory()).isNotEmpty().extracting(PayrollCreditDetailView.StatutoryLine::lineKind)
                .containsOnly(StatutoryLineKind.CALCULATED);

        PayrollCreditDetailView ofRaise = creditQueries.get(raise.id());

        assertThat(ofRaise.credit().creditType()).isEqualTo(CreditType.CORRECTION);
        assertThat(ofRaise.credit().correctsCreditId()).isEqualTo(original.id());
        assertThat(ofRaise.payrollCorrectionId()).isEqualTo(longer.payrollCorrectionId());
        assertThat(ofRaise.toRecover()).isFalse();
        assertThat(ofRaise.corrections()).as("a correction lists no corrections of its own").isNull();
        PayrollCreditDetailView.CorrectionHeader header = ofRaise.correction();
        assertThat(header.id()).isEqualTo(longer.payrollCorrectionId());
        assertThat(header.attendanceApprovalId()).isEqualTo(postings.approvalOf(longer));
        assertThat(header.reason()).isEqualTo(REASON);
        assertThat(header.changeSummary()).isEqualTo("Check-out 13:00 → 18:00");
        assertThat(header.requestedByAdminId()).isEqualTo(fx.adminId());
        assertThat(header.requestedBy()).isEqualTo(new ActorRef(fx.adminId(), MAKER_NAME, ActorType.ADMIN));
        assertThat(header.approvedByAdminId()).isEqualTo(fx.approverId());
        assertThat(header.approvedBy()).isEqualTo(new ActorRef(fx.approverId(), CHECKER_NAME, ActorType.ADMIN));
        assertThat(header.selfApproved()).isFalse();
        assertThat(header.postedAt()).isEqualTo(headerCreatedAt(longer.payrollCorrectionId()));
        PayrollCreditDetailView.OriginalCredit corrected = ofRaise.original();
        assertThat(corrected.id()).isEqualTo(original.id());
        assertThat(corrected.creditType()).isEqualTo(CreditType.DAY);
        assertThat(corrected.creditDate()).isEqualTo(OCT_6);
        assertThat(corrected.payrollMonth()).isEqualTo(OCTOBER);
        assertThat(corrected.status()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(corrected.grossAmount()).isEqualByComparingTo(original.gross());
        assertThat(corrected.netAmount()).isEqualByComparingTo(original.net());
        assertThat(ofRaise.earnings()).isNotEmpty().extracting(PayrollCreditDetailView.EarningLine::lineKind)
                .containsOnly(EarningLineKind.ARREARS);
        assertThat(ofRaise.statutory()).isNotEmpty().extracting(PayrollCreditDetailView.StatutoryLine::lineKind)
                .containsOnly(StatutoryLineKind.CORRECTION);

        PayrollCreditDetailView ofCut = creditQueries.get(cut.id());

        assertThat(ofCut.toRecover()).isTrue();
        assertThat(ofCut.original().id()).isEqualTo(original.id());
        assertThat(ofCut.correction().selfApproved()).isTrue();
        assertThat(ofCut.correction().changeSummary()).isEqualTo("Check-out 18:00 → 15:00");
        assertThat(ofCut.correction().requestedBy()).isEqualTo(new ActorRef(fx.adminId(), MAKER_NAME, ActorType.ADMIN));
        assertThat(ofCut.correction().approvedBy()).as("the maker approved it themselves")
                .isEqualTo(ofCut.correction().requestedBy());
    }

    // ===================================================================================== the corrections list

    /**
     * AS-65: one row per header and payroll month, newest posting first. The morning correction's two credits (the
     * day's and the overtime's) are one row with their sums; RELEASED and below zero, their net is to recover, shown as
     * a positive amount. The whole-day correction pays more: nothing to recover. Each row carries the header's audit
     * fields, its admins by name.
     */
    @Test
    void theCorrectionsList_hasOneRowPerHeaderAndMonth_newestFirst_withItsSumsAndWhatIsToRecover() {
        Company company = fx.newCompany();
        UsualDay usual = usualDay(company);

        PageResponse<PayrollCorrectionRowView> october = creditQueries.listCorrections(company.id(), OCTOBER,
                PageRequest.of(0, 20));

        assertThat(october.content()).extracting(PayrollCorrectionRowView::payrollCorrectionId).as("newest first")
                .containsExactly(usual.wholeDay().payrollCorrectionId(), usual.morning().payrollCorrectionId());
        assertThat(october.totalElements()).isEqualTo(2);

        PayrollCorrectionRowView morning = october.content().get(1);
        BigDecimal morningNet = usual.dayFix().net().add(usual.overtimeFix().net());
        assertThat(morning.payrollMonth()).isEqualTo(OCTOBER);
        assertThat(morning.companyId()).isEqualTo(company.id());
        assertThat(morning.vacancyApplicationId()).isEqualTo(usual.assignment().applicationId());
        assertThat(morning.workerId()).isEqualTo(usual.assignment().workerId());
        assertThat(morning.workDate()).isEqualTo(OCT_5);
        assertThat(morning.reason()).isEqualTo(REASON);
        assertThat(morning.changeSummary()).isEqualTo(MORNING_SUMMARY);
        assertThat(morning.requestedByAdminId()).isEqualTo(fx.adminId());
        assertThat(morning.requestedBy()).isEqualTo(new ActorRef(fx.adminId(), MAKER_NAME, ActorType.ADMIN));
        assertThat(morning.approvedByAdminId()).isEqualTo(fx.approverId());
        assertThat(morning.approvedBy()).isEqualTo(new ActorRef(fx.approverId(), CHECKER_NAME, ActorType.ADMIN));
        assertThat(morning.selfApproved()).isFalse();
        assertThat(morning.postedAt()).isEqualTo(headerCreatedAt(usual.morning().payrollCorrectionId()));
        assertThat(morning.status()).as("Daily pay: released at once, both credits").isEqualTo(
                PayrollCreditStatus.RELEASED);
        assertThat(morning.creditCount()).as("the day's and the overtime's corrections").isEqualTo(2);
        assertThat(morning.grossChange())
                .isEqualByComparingTo(usual.dayFix().gross().add(usual.overtimeFix().gross()));
        assertThat(morning.netChange()).isEqualByComparingTo(morningNet).isNegative();
        assertThat(morning.toRecover()).isEqualByComparingTo(morningNet.negate());

        PayrollCorrectionRowView wholeDay = october.content().get(0);
        assertThat(wholeDay.workDate()).isEqualTo(OCT_6);
        assertThat(wholeDay.changeSummary()).isNull();
        assertThat(wholeDay.status()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(wholeDay.creditCount()).isEqualTo(1);
        assertThat(wholeDay.grossChange()).isEqualByComparingTo(usual.wholeDayFix().gross());
        assertThat(wholeDay.netChange()).isEqualByComparingTo(usual.wholeDayFix().net()).isPositive();
        assertThat(wholeDay.toRecover()).isEqualByComparingTo(ZERO);
    }

    /**
     * A header's credits paid in two months give it a row in each (AS-65), and the list filters by company, by month,
     * by both or by neither (each filter left out is bound as a null UUID or date). No posting today splits one header
     * across months (both originals of the day are October's, and a correction goes to the first month not released
     * from its original's), but a HELD correction moved at its trial's release can land elsewhere (AS-27), so the
     * overtime correction is moved to November with SQL to prove the grouping. A sort asked for is ignored: the order
     * is fixed.
     */
    @Test
    void theCorrectionsList_splitsAHeaderAcrossMonths_andFiltersByCompanyAndMonthOrNeither() {
        Company company = fx.newCompany();
        Company other = fx.newCompany();
        Assignment a = dailyWithOvertime(company);
        Assignment b = daily(other, false);
        Credited day5 = postings.credit(a, OCT_5, EIGHT_PM, 120, true, Trial.NONE);
        Credited otherDay = postings.credit(b, OCT_5, ONE_PM);
        CorrectionResult morning = postings.post(correctedTo(a, day5, ONE_PM, 0, true, Trial.NONE));
        CorrectionResult otherWholeDay = postings.post(correctedTo(b, otherDay, SHIFT_END));
        CreditRow dayFix = postings.correctionOf(a, morning, day5.ofType("DAY").id()).credit();
        CreditRow overtimeFix = postings.correctionOf(a, morning, day5.ofType("OVERTIME").id()).credit();
        jdbc.update("UPDATE payroll_credit SET payroll_month = ? WHERE id = ?", NOV_1, overtimeFix.id());
        UUID header = morning.payrollCorrectionId();
        UUID otherHeader = otherWholeDay.payrollCorrectionId();

        PageResponse<PayrollCorrectionRowView> everyMonth = creditQueries.listCorrections(company.id(), null,
                PageRequest.of(0, 20, Sort.by("payrollMonth").descending()));

        assertThat(everyMonth.content()).extracting(PayrollCorrectionRowView::payrollCorrectionId)
                .containsExactly(header, header);
        assertThat(everyMonth.content()).extracting(PayrollCorrectionRowView::payrollMonth).as("by month")
                .containsExactly(OCTOBER, NOVEMBER);
        assertThat(everyMonth.content()).extracting(PayrollCorrectionRowView::creditCount).containsExactly(1, 1);
        assertThat(everyMonth.content().get(0).netChange()).isEqualByComparingTo(dayFix.net());
        assertThat(everyMonth.content().get(1).netChange()).isEqualByComparingTo(overtimeFix.net());
        assertThat(everyMonth.content().get(1).toRecover()).isEqualByComparingTo(overtimeFix.net().negate());
        assertThat(everyMonth.totalElements()).isEqualTo(2);

        assertThat(creditQueries.listCorrections(company.id(), OCTOBER, PageRequest.of(0, 20)).content())
                .extracting(PayrollCorrectionRowView::payrollCorrectionId, PayrollCorrectionRowView::payrollMonth)
                .containsExactly(tuple(header, OCTOBER));
        assertThat(creditQueries.listCorrections(company.id(), NOVEMBER, PageRequest.of(0, 20)).content())
                .extracting(PayrollCorrectionRowView::payrollCorrectionId, PayrollCorrectionRowView::payrollMonth)
                .containsExactly(tuple(header, NOVEMBER));
        assertThat(creditQueries.listCorrections(other.id(), null, PageRequest.of(0, 20)).content())
                .extracting(PayrollCorrectionRowView::payrollCorrectionId).containsExactly(otherHeader);
        PageResponse<PayrollCorrectionRowView> nothing = creditQueries.listCorrections(other.id(), NOVEMBER,
                PageRequest.of(0, 20));
        assertThat(nothing.content()).isEmpty();
        assertThat(nothing.totalElements()).isZero();

        // Every company: the test's rows among whatever else the shared database holds (newest first, so on page 1).
        assertThat(rowsOf(creditQueries.listCorrections(null, OCTOBER, PageRequest.of(0, 100)), header, otherHeader))
                .extracting(PayrollCorrectionRowView::payrollCorrectionId, PayrollCorrectionRowView::payrollMonth)
                .containsExactly(tuple(otherHeader, OCTOBER), tuple(header, OCTOBER));
        assertThat(rowsOf(creditQueries.listCorrections(null, null, PageRequest.of(0, 100)), header, otherHeader))
                .extracting(PayrollCorrectionRowView::payrollCorrectionId, PayrollCorrectionRowView::payrollMonth)
                .containsExactly(tuple(otherHeader, OCTOBER), tuple(header, OCTOBER), tuple(header, NOVEMBER));

        // Paged: one row a page.
        PageResponse<PayrollCorrectionRowView> firstPage = creditQueries.listCorrections(company.id(), null,
                PageRequest.of(0, 1));
        assertThat(firstPage.content()).extracting(PayrollCorrectionRowView::payrollMonth).containsExactly(OCTOBER);
        assertThat(firstPage.totalElements()).isEqualTo(2);
        assertThat(firstPage.totalPages()).isEqualTo(2);
        assertThat(firstPage.first()).isTrue();
        assertThat(firstPage.last()).isFalse();
        PageResponse<PayrollCorrectionRowView> secondPage = creditQueries.listCorrections(company.id(), null,
                PageRequest.of(1, 1));
        assertThat(secondPage.content()).extracting(PayrollCorrectionRowView::payrollMonth).containsExactly(NOVEMBER);
        assertThat(secondPage.last()).isTrue();
    }

    // ================================================================================================ pay slip

    /**
     * AS-65: October's pay slip lists the month's corrections in work-date order, each with the type of the credit it
     * corrects, the header's text of the change and reason, its amounts and whether it is to recover. "To recover" is
     * the net of the RELEASED corrections below zero, rounded like the negative net it is, shown positive (AS-10). The
     * totals and line items include the corrections.
     */
    @Test
    void thePayslip_listsTheMonthsCorrections_withWhatIsToRecover_andItsTotalsIncludeThem() {
        UsualDay usual = usualDay(fx.newCompany());

        PayslipView slip = reports.payslip(usual.assignment().workerId(), OCTOBER);

        List<CreditRow> paid = fx.credits(usual.assignment().applicationId());
        assertThat(paid).as("three originals and three corrections, all RELEASED in October").hasSize(6)
                .allSatisfy(c -> {
                    assertThat(c.payrollMonth()).isEqualTo(OCT_1);
                    assertThat(c.status()).isEqualTo("RELEASED");
                });
        assertThat(slip.corrections()).extracting(PayslipView.Correction::workDate).as("by work date")
                .containsExactly(OCT_5, OCT_5, OCT_6);
        assertThat(slip.corrections().get(2).creditId()).isEqualTo(usual.wholeDayFix().id());
        assertCorrectionLine(slip, usual.dayFix(), usual.morning().payrollCorrectionId(), OCT_5, CreditType.DAY,
                MORNING_SUMMARY, true);
        assertCorrectionLine(slip, usual.overtimeFix(), usual.morning().payrollCorrectionId(), OCT_5,
                CreditType.OVERTIME, MORNING_SUMMARY, true);
        assertCorrectionLine(slip, usual.wholeDayFix(), usual.wholeDay().payrollCorrectionId(), OCT_6, CreditType.DAY,
                null, false);

        BigDecimal recoverable = usual.dayFix().net().add(usual.overtimeFix().net());
        assertThat(slip.toRecover()).isEqualByComparingTo(monthFigure(recoverable).negate()).isPositive();
        // Rule P (step 2c) on every credit of the month, the corrections included.
        RulePFigures figures = figures(usual.assignment(), OCT_1);
        assertThat(figures.exactNet()).isEqualByComparingTo(sum(paid, CreditRow::net));
        assertThat(slip.totalGross()).isEqualByComparingTo(figures.gross());
        assertThat(slip.totalWorkerStatutory()).isEqualByComparingTo(figures.workerStatutory());
        assertThat(slip.totalCompanyStatutory()).isEqualByComparingTo(figures.companyStatutory());
        assertThat(slip.totalNet()).isEqualByComparingTo(figures.net());
        assertThat(slip.totalReleasedNet()).as("the money credited, before the round off (AZ-13)")
                .isEqualByComparingTo(monthFigure(sum(paid, CreditRow::net)));
        assertThat(slip.totalPendingNet()).isEqualByComparingTo(ZERO);
        assertThat(slip.lineItems()).extracting(PayrollCreditView::id)
                .containsExactlyInAnyOrderElementsOf(paid.stream().map(CreditRow::id).toList());
    }

    /**
     * A month whose only credit is a correction (October was released, so the correction of 5 Oct is paid in
     * November): November's slip names the corrected credit's type (read in one batch, the original being October's),
     * and its "to recover" and totals are the correction's. October's slip is unchanged: no corrections, nothing to
     * recover.
     */
    @Test
    void aPayslipOfAMonthWithOnlyACorrection_namesTheCorrectedTypeFromTheEarlierMonth() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false);
        Credited day = postings.credit(a, OCT_5, SHIFT_END);
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        CorrectionResult shorter = postings.post(correctedTo(a, day, ONE_PM), "Check-out 18:00 → 13:00", false);
        CreditRow fix = postings.correctionOf(a, shorter, day.only().id()).credit();
        assertThat(fix.payrollMonth()).as("October is released").isEqualTo(NOV_1);

        PayslipView november = reports.payslip(a.workerId(), NOVEMBER);

        assertThat(november.corrections()).singleElement().satisfies(line -> {
            assertThat(line.creditId()).isEqualTo(fix.id());
            assertThat(line.payrollCorrectionId()).isEqualTo(shorter.payrollCorrectionId());
            assertThat(line.workDate()).isEqualTo(OCT_5);
            assertThat(line.correctedCreditType()).isEqualTo(CreditType.DAY);
            assertThat(line.changeSummary()).isEqualTo("Check-out 18:00 → 13:00");
            assertThat(line.status()).isEqualTo(PayrollCreditStatus.RELEASED);
            assertThat(line.toRecover()).isTrue();
        });
        assertThat(november.toRecover()).isEqualByComparingTo(monthFigure(fix.net()).negate());
        RulePFigures novemberFigures = figures(a, NOV_1);
        assertThat(novemberFigures.exactNet()).isEqualByComparingTo(fix.net());
        assertThat(november.totalGross()).isEqualByComparingTo(novemberFigures.gross());
        assertThat(november.totalNet()).as("a negative net moves toward zero").isEqualByComparingTo(novemberFigures.net())
                .isNegative();
        assertThat(november.lineItems()).extracting(PayrollCreditView::id).containsExactly(fix.id());

        PayslipView october = reports.payslip(a.workerId(), OCTOBER);

        assertThat(october.corrections()).isEmpty();
        assertThat(october.toRecover()).isEqualByComparingTo(ZERO);
        assertThat(october.totalNet()).isEqualByComparingTo(figures(a, OCT_1).net());
    }

    // ============================================================================================ salary sheet

    /** AS-64: a day corrected to Absent in its own month nets to nothing there, so it no longer counts as a day. */
    @Test
    void theSalarySheet_dropsADayCorrectedToAbsentInTheSameMonth() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false);
        postings.credit(a, OCT_5, SHIFT_END);
        Credited day6 = postings.credit(a, OCT_6, SHIFT_END);
        assertThat(sheetRow(company, OCTOBER, a.workerId()).creditDaysCount()).isEqualTo(2);

        postings.post(absentOn(a, day6));

        SalarySheetRowView row = sheetRow(company, OCTOBER, a.workerId());
        assertThat(row.creditDaysCount()).as("6 Oct and its correction net to nothing").isEqualTo(1);
        List<CreditRow> paid = fx.credits(a.applicationId());
        RulePFigures figures = figures(a, OCT_1);
        assertThat(figures.exactNet()).as("the money includes the correction")
                .isEqualByComparingTo(sum(paid, CreditRow::net));
        assertThat(row.totalGross()).isEqualByComparingTo(figures.gross());
        assertThat(row.totalNet()).isEqualByComparingTo(figures.net());
    }

    /**
     * AS-64: corrections paid in a later month (October was released) never change a day count. October keeps both its
     * days although 5 Oct was corrected to Absent (a closed month is never recomputed); November, which holds only the
     * two corrections, shows their money and no day, the whole-day correction of 6 Oct included.
     */
    @Test
    void theSalarySheet_correctionsPaidInALaterMonth_neitherAddADayThereNorRemoveOneFromTheEarlierMonth() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false);
        Credited day5 = postings.credit(a, OCT_5, SHIFT_END);
        Credited day6 = postings.credit(a, OCT_6, ONE_PM);
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());

        postings.post(absentOn(a, day5));
        postings.post(correctedTo(a, day6, SHIFT_END));

        List<CreditRow> fixes = fx.corrections(a.applicationId()).stream().map(CorrectionRow::credit).toList();
        assertThat(fixes).hasSize(2).allSatisfy(c -> assertThat(c.payrollMonth()).isEqualTo(NOV_1));
        assertThat(sheetRow(company, OCTOBER, a.workerId()).creditDaysCount()).as("October keeps both days")
                .isEqualTo(2);
        SalarySheetRowView november = sheetRow(company, NOVEMBER, a.workerId());
        assertThat(november.creditDaysCount()).as("November shows the money only").isZero();
        RulePFigures figures = figures(a, NOV_1);
        assertThat(figures.exactNet()).isEqualByComparingTo(sum(fixes, CreditRow::net));
        assertThat(november.totalGross()).isEqualByComparingTo(figures.gross());
        assertThat(november.totalNet()).isEqualByComparingTo(figures.net());
    }

    /**
     * AS-64: a day and its corrections in the same month are one day: an increase (the morning corrected to a whole
     * day) keeps one day, and so does a decrease that still leaves pay.
     */
    @Test
    void theSalarySheet_keepsADayOnce_afterAnIncreaseOrADecreaseInTheSameMonth() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false);
        Credited day = postings.credit(a, OCT_5, ONE_PM);
        assertThat(sheetRow(company, OCTOBER, a.workerId()).creditDaysCount()).isEqualTo(1);

        postings.post(correctedTo(a, day, SHIFT_END));

        assertThat(sheetRow(company, OCTOBER, a.workerId()).creditDaysCount()).as("after the increase").isEqualTo(1);

        postings.post(correctedTo(a, day, THREE_PM));

        assertThat(sheetRow(company, OCTOBER, a.workerId()).creditDaysCount()).as("after the decrease").isEqualTo(1);
    }

    // ================================================================================================ ECR/ESIC

    /**
     * Plan §18 AS-23: the ECR/ESIC file's wages are the statutory lines' bases, and a correction's lines carry the base
     * differences, so they count in the month the correction is paid. The morning of 5 Oct is paid in October;
     * October is released, then the day is corrected to a whole day, so the correction is paid in November. November's
     * file shows the correction's EPF and ESIC lines: their base differences as wages, their amounts, by report field.
     * October's file is unchanged (the original's lines only).
     */
    @Test
    void theEcrFile_countsACorrectionsStatutoryBaseDifferenceAsWagesInTheMonthItIsPaid() {
        Company company = fx.newCompany();
        Assignment a = daily(company, false);
        Credited day = postings.credit(a, OCT_5, ONE_PM);
        monthCloses.closeEarnings(company.id(), OCTOBER, fx.adminId());
        List<EcrEsicRowView.Field> octoberBefore = ecrFields(company, OCTOBER, a.workerId());
        assertThat(octoberBefore).containsExactlyInAnyOrderElementsOf(reportFieldsOf(day.only().id()));

        CorrectionResult longer = postings.post(correctedTo(a, day, SHIFT_END));

        CreditRow fix = postings.correctionOf(a, longer, day.only().id()).credit();
        assertThat(fix.payrollMonth()).as("October is released").isEqualTo(NOV_1);
        List<EcrEsicRowView.Field> november = ecrFields(company, NOVEMBER, a.workerId());
        assertThat(november).containsExactlyInAnyOrderElementsOf(reportFieldsOf(fix.id()));
        assertThat(november).filteredOn(f -> "EPF".equals(f.categoryCode()) && f.paidBy() == PaidBy.WORKER)
                .as("the afternoon's EPF wages (the employee share)").singleElement()
                .satisfies(f -> assertThat(f.wages()).isPositive());
        assertThat(ecrFields(company, OCTOBER, a.workerId())).as("October's file is unchanged")
                .isEqualTo(octoberBefore);
    }

    // ============================================================================================== scenarios

    /** A Daily ₹1,000 assignment for October for a new worker at {@code company}. */
    private Assignment daily(Company company, boolean overtimeAllowed) {
        return fx.assign(fx.newWorker(), company, VacancyType.DAILY, DAILY_RATE, OCT_1, OCT_31, overtimeAllowed, null,
                null, false);
    }

    private Assignment dailyWithOvertime(Company company) {
        return daily(company, true);
    }

    /** The usual day of this class, credited and corrected (see the class Javadoc). */
    private record UsualDay(Assignment assignment, Credited day5, Credited day6, CorrectionResult morning,
                            UUID morningApproval, CreditRow dayFix, CreditRow overtimeFix, CorrectionResult wholeDay,
                            UUID wholeDayApproval, CreditRow wholeDayFix) {
    }

    /**
     * 5 Oct worked to 20:00 with 2 hours of approved overtime, corrected to a morning with no overtime (attendance's
     * text of the change sent with spaces around it); 6 Oct worked only the morning, corrected to a whole day (no
     * text). Both are posted by the test admin and approved by the second admin.
     */
    private UsualDay usualDay(Company company) {
        Assignment a = dailyWithOvertime(company);
        Credited day5 = postings.credit(a, OCT_5, EIGHT_PM, 120, true, Trial.NONE);
        Credited day6 = postings.credit(a, OCT_6, ONE_PM, null, true, Trial.NONE);
        CorrectionResult morning = postings.post(correctedTo(a, day5, ONE_PM, 0, true, Trial.NONE),
                "  " + MORNING_SUMMARY + "  ", false);
        CorrectionResult wholeDay = postings.post(correctedTo(a, day6, SHIFT_END, null, true, Trial.NONE));
        CreditRow dayFix = postings.correctionOf(a, morning, day5.ofType("DAY").id()).credit();
        CreditRow overtimeFix = postings.correctionOf(a, morning, day5.ofType("OVERTIME").id()).credit();
        CreditRow wholeDayFix = postings.correctionOf(a, wholeDay, day6.only().id()).credit();
        assertThat(List.of(dayFix, overtimeFix)).as("the morning takes money back")
                .allSatisfy(c -> assertThat(c.net()).isNegative());
        assertThat(wholeDayFix.net()).as("the whole day pays more").isPositive();
        return new UsualDay(a, day5, day6, morning, postings.approvalOf(morning), dayFix, overtimeFix, wholeDay,
                postings.approvalOf(wholeDay), wholeDayFix);
    }

    // ================================================================================================ checking

    /** One credit of a posted correction as {@code findPosted} returns it, against the saved credit. */
    private static void assertPosted(PostedCorrection posted, CreditRow saved, UUID originalId, String correctedType,
                                     boolean toRecover) {
        List<PostedCorrectionCredit> found = posted.credits().stream()
                .filter(c -> c.creditId().equals(saved.id()))
                .toList();
        assertThat(found).as("the posted credit %s", saved.id()).hasSize(1);
        PostedCorrectionCredit credit = found.get(0);
        assertThat(credit.correctsCreditId()).isEqualTo(originalId);
        assertThat(credit.correctedCreditType()).isEqualTo(correctedType);
        assertThat(credit.payrollMonth()).isEqualTo(OCTOBER);
        assertThat(credit.status()).isEqualTo("RELEASED");
        assertThat(credit.releaseKind()).as("Daily: released at once").isEqualTo("AT_ONCE");
        assertThat(credit.grossChange()).isEqualByComparingTo(saved.gross());
        assertThat(credit.netChange()).isEqualByComparingTo(saved.net());
        assertThat(credit.toRecover()).isEqualTo(toRecover);
    }

    /** One line of a pay slip's Corrections block, against the saved correction credit. */
    private static void assertCorrectionLine(PayslipView slip, CreditRow saved, UUID headerId, LocalDate workDate,
                                             CreditType correctedType, String changeSummary, boolean toRecover) {
        List<PayslipView.Correction> found = slip.corrections().stream()
                .filter(c -> c.creditId().equals(saved.id()))
                .toList();
        assertThat(found).as("the pay slip's line of %s", saved.id()).hasSize(1);
        PayslipView.Correction line = found.get(0);
        assertThat(line.payrollCorrectionId()).isEqualTo(headerId);
        assertThat(line.workDate()).isEqualTo(workDate);
        assertThat(line.correctedCreditType()).isEqualTo(correctedType);
        assertThat(line.changeSummary()).isEqualTo(changeSummary);
        assertThat(line.reason()).isEqualTo(REASON);
        assertThat(line.grossChange()).isEqualByComparingTo(saved.gross());
        assertThat(line.workerStatutoryChange()).isEqualByComparingTo(saved.workerStatutory());
        assertThat(line.netChange()).isEqualByComparingTo(saved.net());
        assertThat(line.status()).isEqualTo(PayrollCreditStatus.RELEASED);
        assertThat(line.toRecover()).isEqualTo(toRecover);
    }

    /** The company's salary sheet row for the month: the test's one worker. */
    private SalarySheetRowView sheetRow(Company company, YearMonth month, UUID workerId) {
        List<SalarySheetRowView> rows = reports.salarySheet(company.id(), month);
        assertThat(rows).extracting(SalarySheetRowView::workerId).as("the company's one worker")
                .containsExactly(workerId);
        return rows.get(0);
    }

    /** The company's ECR/ESIC fields for the month: the test's one worker. */
    private List<EcrEsicRowView.Field> ecrFields(Company company, YearMonth month, UUID workerId) {
        List<EcrEsicRowView> rows = reports.ecrEsicFile(company.id(), month);
        assertThat(rows).extracting(EcrEsicRowView::workerId).as("the company's one worker").containsExactly(workerId);
        return rows.get(0).fields();
    }

    /**
     * The ECR/ESIC fields one credit's EPF and ESIC lines make on their own, added up here with SQL from the saved lines
     * and their rate rows: per category, report field and payer, wages = the bases and amount = the amounts, each
     * rounded as a month's figure.
     */
    /**
     * The ECR / ESIC fields a month holding only this credit shows (plan §18 AZ-14): each field's wages are its bases
     * half-up to the paisa, and its amount adds up the field's statutory rows, each half-up to the paisa (V98 set every
     * rate row's rule to NONE).
     */
    private List<EcrEsicRowView.Field> reportFieldsOf(UUID creditId) {
        return jdbc.query("SELECT code, report_field, paid_by, ROUND(SUM(wages), 2) AS wages, SUM(amount) AS amount "
                        + "FROM (SELECT cat.code, r.report_field, s.paid_by, SUM(s.base_amount) AS wages, "
                        + "ROUND(SUM(s.amount), 2) AS amount FROM payroll_credit_statutory s "
                        + "JOIN statutory_component_rate r ON r.id = s.statutory_component_rate_id "
                        + "JOIN statutory_category_version v ON v.id = r.statutory_category_version_id "
                        + "JOIN statutory_category cat ON cat.id = v.statutory_category_id "
                        + "WHERE s.payroll_credit_id = ? AND cat.code IN ('EPF', 'ESIC') "
                        + "GROUP BY cat.code, r.report_field, s.paid_by, s.statutory_component_id) AS row_sums "
                        + "GROUP BY code, report_field, paid_by",
                (rs, rowNum) -> new EcrEsicRowView.Field(rs.getString("report_field"), rs.getString("code"),
                        PaidBy.valueOf(rs.getString("paid_by")), rs.getBigDecimal("wages"),
                        rs.getBigDecimal("amount")),
                creditId);
    }

    /** Rule P's figures of the assignment's worker at its company in a payroll month (its 1st). */
    private RulePFigures figures(Assignment a, LocalDate payrollMonth) {
        return RulePFigures.of(jdbc, a.workerId(), a.companyId(), payrollMonth);
    }

    /** The rows of a corrections list page that belong to these headers, in the page's order. */
    private static List<PayrollCorrectionRowView> rowsOf(PageResponse<PayrollCorrectionRowView> page,
                                                         UUID... headerIds) {
        Set<UUID> wanted = Set.of(headerIds);
        return page.content().stream().filter(r -> wanted.contains(r.payrollCorrectionId())).toList();
    }

    /** When a header was saved: its {@code created_at}, read with plain SQL. */
    private Instant headerCreatedAt(UUID headerId) {
        return jdbc.queryForObject("SELECT created_at FROM payroll_correction WHERE id = ?", OffsetDateTime.class,
                headerId).toInstant();
    }
}
