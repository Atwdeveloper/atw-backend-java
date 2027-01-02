package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.attendance.jobs.application.PayrollCreditSweepService;
import in.anytimework.atwbackend.payroll.application.MinWageReportRowView;
import in.anytimework.atwbackend.payroll.application.MinWageReportService;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditSearchCriteria;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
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
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_1;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.OCT_31;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_END;
import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The minimum-wage report and the credit list's two minimum-wage filters (payroll redesign step 2g, plan §18 BA), on
 * real credits: a Salary month whose days are topped up (₹9,000 in 31-day October is ₹290.32 a day, under the ₹300
 * minimum wage) and Piece Rate days below the minimum wage (₹200 a piece; the Piece Rate top-up switch is Off).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MinWageReportIntegrationTest {

    private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
    private static final LocalDate OCT_3 = LocalDate.of(2026, 10, 3);
    /** Mondays (4 Oct 2026 is a Sunday, the test vacancies' week-off). */
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final LocalDate OCT_6 = LocalDate.of(2026, 10, 6);
    private static final BigDecimal RATE_PER_PIECE = new BigDecimal("200.00");

    @Autowired
    private ApplicationContext context;
    @Autowired
    private MinWageReportService report;
    @Autowired
    private PayrollCreditQueryService creditQueries;
    @Autowired
    private PayrollCreditSweepService sweep;
    @Autowired
    private PayrollCreditIngestionService ingestion;
    @Autowired
    private PayrollCorrectionService corrections;

    private CreditTestFixture fx;

    @BeforeAll
    void createMasterData() {
        fx = new CreditTestFixture(context);
        fx.createMasterData();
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

    @Test
    void aToppedUpSalaryMonth_isOneRowWithItsDaysAndTopUpMoney() {
        Assignment a = toppedUpSalary(fx.newWorker());
        List<CreditRow> credits = fx.credits(a.applicationId());
        assertThat(credits).hasSize(3).allSatisfy(c -> assertThat(c.minWageTopUp()).isPositive());

        List<MinWageReportRowView> rows = report.report(OCTOBER, a.companyId());

        MinWageReportRowView row = only(rows, a.vacancyId());
        assertThat(row.companyId()).isEqualTo(a.companyId());
        assertThat(row.companyName()).isNotBlank().isNotEqualTo("Unknown company");
        assertThat(row.vacancyCode()).isNotBlank().isNotEqualTo("Unknown vacancy");
        assertThat(row.vacancyType()).isEqualTo("SALARY");
        assertThat(row.workers()).isEqualTo(1);
        assertThat(row.toppedUpDays()).isEqualTo(3);
        assertThat(row.topUpTotal()).isEqualByComparingTo(sumTopUps(credits).setScale(2, RoundingMode.HALF_UP));
        assertThat(row.topUpTotal().scale()).isEqualTo(2);
        assertThat(row.belowMinimumDays()).isZero();
    }

    @Test
    void pieceRateDaysBelowTheMinimum_areCountedButNotToppedUp_andEveryCompanyIsListedWithoutAFilter() {
        Assignment piece = fx.assign(fx.newWorker(), fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, OCT_1,
                OCT_31, false, null, null, false);
        creditPieces(piece, OCT_5, BigDecimal.ONE);     // ₹200: below ₹300
        creditPieces(piece, OCT_6, new BigDecimal("3"));    // ₹600: above it
        Assignment salary = toppedUpSalary(fx.newWorker());

        List<MinWageReportRowView> rows = report.report(OCTOBER, null);

        MinWageReportRowView pieceRow = only(rows, piece.vacancyId());
        assertThat(pieceRow.vacancyType()).isEqualTo("PIECE_RATE");
        assertThat(pieceRow.belowMinimumDays()).isEqualTo(1);
        assertThat(pieceRow.toppedUpDays()).isZero();
        assertThat(pieceRow.topUpTotal()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(pieceRow.workers()).isEqualTo(1);
        assertThat(only(rows, salary.vacancyId()).toppedUpDays()).as("listed with no company filter").isEqualTo(3);
    }

    @Test
    void aPieceDayCorrectedAboveTheMinimum_dropsOffTheReport() {
        Assignment piece = fx.assign(fx.newWorker(), fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, OCT_1,
                OCT_31, false, null, null, false);
        UUID attendanceId = creditPieces(piece, OCT_5, BigDecimal.ONE);
        assertThat(only(report.report(OCTOBER, piece.companyId()), piece.vacancyId()).belowMinimumDays())
                .isEqualTo(1);

        PayrollIngestionRequest corrected = worked(piece, OCT_5, attendanceId, new BigDecimal("2"));   // ₹400
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approval = fx.correctionApproval(attendanceId);
        corrections.correctDay(corrected, new CorrectionMeta(approval, "Two pieces, not one", fx.adminId(),
                fx.approverId(), false, preview.fingerprint()));

        assertThat(report.report(OCTOBER, piece.companyId())).as("the newest row of the day is not below")
                .noneMatch(r -> piece.vacancyId().equals(r.vacancyId()));
    }

    @Test
    void theCreditListFilters_findTheToppedUpAndTheBelowMinimumCredits() {
        Assignment salary = toppedUpSalary(fx.newWorker());
        Assignment piece = fx.assign(fx.newWorker(), fx.company(), VacancyType.PIECE_RATE, RATE_PER_PIECE, OCT_1,
                OCT_31, false, null, null, false);
        creditPieces(piece, OCT_5, BigDecimal.ONE);

        assertThat(count(salary, true, null)).isEqualTo(3);
        assertThat(count(salary, false, null)).isZero();
        assertThat(count(salary, null, true)).isZero();
        assertThat(count(piece, null, true)).isEqualTo(1);
        assertThat(count(piece, true, null)).isZero();
        assertThat(count(piece, null, false)).isZero();
    }

    @Test
    void anUnknownCompany_is404_andAMonthWithNothingBelowTheMinimum_isEmpty() {
        assertThatThrownBy(() -> report.report(OCTOBER, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        Assignment daily = fx.assign(fx.newWorker(), fx.company(), VacancyType.DAILY, new BigDecimal("1000.00"),
                OCT_1, OCT_31, false, null, null, false);
        UUID attendanceId = fx.present(daily, OCT_5, SHIFT_START, SHIFT_END, null);
        ingestion.ingestDay(CreditTestFixture.request(daily, false, Trial.NONE,
                CreditTestFixture.worked(OCT_5, attendanceId, SHIFT_START, SHIFT_END)));

        assertThat(report.report(OCTOBER, daily.companyId())).noneMatch(r -> daily.vacancyId().equals(r.vacancyId()));
    }

    /** ₹9,000 a month, worked 1 to 3 Oct (Thursday to Saturday): each day ₹290.32, topped up to ₹300. */
    private Assignment toppedUpSalary(UUID worker) {
        Assignment a = fx.assign(worker, fx.company(), VacancyType.SALARY, new BigDecimal("9000.00"), OCT_1, OCT_3,
                false, null, null, false);
        fx.presentEveryWorkingDay(a, OCT_1, OCT_3);
        sweep.sweepOne(a.applicationId());
        return a;
    }

    /** Credits a Piece Rate day worked 09:00 to 18:00 with these units; returns its attendance row. */
    private UUID creditPieces(Assignment a, LocalDate date, BigDecimal units) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, SHIFT_END, null);
        assertThat(ingestion.ingestDay(worked(a, date, attendanceId, units))).isPositive();
        return attendanceId;
    }

    private static PayrollIngestionRequest worked(Assignment a, LocalDate date, UUID attendanceId, BigDecimal units) {
        return CreditTestFixture.request(a, false, Trial.NONE, CreditTestFixture.worked(date, attendanceId,
                SHIFT_START, SHIFT_END, false, null, units, false));
    }

    private long count(Assignment a, Boolean toppedUp, Boolean below) {
        return creditQueries.list(new PayrollCreditSearchCriteria(null, null, a.applicationId(), null, null, null,
                null, null, null, toppedUp, below), PageRequest.of(0, 50)).totalElements();
    }

    private static MinWageReportRowView only(List<MinWageReportRowView> rows, UUID vacancyId) {
        List<MinWageReportRowView> matching = rows.stream().filter(r -> vacancyId.equals(r.vacancyId())).toList();
        assertThat(matching).as("rows of vacancy %s", vacancyId).hasSize(1);
        return matching.get(0);
    }

    private static BigDecimal sumTopUps(List<CreditRow> credits) {
        return credits.stream().map(CreditRow::minWageTopUp).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
