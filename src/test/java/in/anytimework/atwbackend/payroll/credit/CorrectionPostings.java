package in.anytimework.atwbackend.payroll.credit;

import in.anytimework.atwbackend.payroll.application.lookup.CorrectionMeta;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionResult;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCorrectionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Day;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollIngestionRequest.Trial;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.Assignment;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CorrectionRow;
import in.anytimework.atwbackend.payroll.credit.CreditTestFixture.CreditRow;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static in.anytimework.atwbackend.payroll.credit.CreditTestFixture.SHIFT_START;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Credits days and posts their corrections for the step 2a-2 payroll tests (plan §18 AS), the way
 * {@code PayrollCorrectionIntegrationTest} does for step 2a-1: a day is credited through the real {@code ingestDay}
 * from an attendance row {@link CreditTestFixture} inserts, as attendance hands it over once it is final; it is
 * corrected through the real {@link PayrollCorrectionService}, the preview first, then the posting under a new approved
 * attendance decision ({@link CreditTestFixture#correctionApproval}) with the fingerprint the preview returned. The
 * rows are committed; {@link CreditTestFixture#cleanUp()} deletes them after each test (correction credits and headers
 * before the attendance rows they point at).
 */
final class CorrectionPostings {

    /** The reason every correction here is posted with. */
    static final String REASON = "The check-out was entered late";
    /** An unpaid trial whose outcome isn't known yet: the day's credits are saved HELD. */
    static final Trial UNPAID_TRIAL_UNDECIDED = new Trial(true, false, false);

    private final CreditTestFixture fx;
    private final PayrollCreditIngestionService ingestion;
    private final PayrollCorrectionService corrections;
    private final JdbcTemplate jdbc;

    CorrectionPostings(CreditTestFixture fx, ApplicationContext context) {
        this.fx = fx;
        this.ingestion = context.getBean(PayrollCreditIngestionService.class);
        this.corrections = context.getBean(PayrollCorrectionService.class);
        this.jdbc = context.getBean(JdbcTemplate.class);
    }

    /** A credited day: its date, the attendance row it was credited from, and its credits (the originals). */
    record Credited(LocalDate date, UUID attendanceId, List<CreditRow> credits) {

        /** The day's one credit. */
        CreditRow only() {
            assertThat(credits).as("one credit on %s", date).hasSize(1);
            return credits.get(0);
        }

        /** The day's credit of one type. */
        CreditRow ofType(String type) {
            List<CreditRow> found = credits.stream().filter(c -> c.type().equals(type)).toList();
            assertThat(found).as("one %s credit on %s", type, date).hasSize(1);
            return found.get(0);
        }
    }

    // ============================================================================================== crediting

    /** A day worked 09:00 to {@code checkOut} (no overtime, no trial), credited; see the full form. */
    Credited credit(Assignment a, LocalDate date, LocalTime checkOut) {
        return credit(a, date, checkOut, null, false, Trial.NONE);
    }

    /**
     * Inserts the day's attendance row (09:00 to {@code checkOut}, with its approved overtime) and hands the day to
     * payroll as attendance does once it is final; returns the row and the day's credits.
     *
     * @param overtimeAllowed the flag the assignment's vacancy was created with
     */
    Credited credit(Assignment a, LocalDate date, LocalTime checkOut, Integer overtimeMinutes, boolean overtimeAllowed,
                    Trial trial) {
        UUID attendanceId = fx.present(a, date, SHIFT_START, checkOut, overtimeMinutes);
        int made = ingestion.ingestDay(workedTo(a, date, attendanceId, checkOut, overtimeMinutes, overtimeAllowed,
                trial));
        assertThat(made).as("credits made for %s", date).isPositive();
        return new Credited(date, attendanceId, originalsOn(a, date));
    }

    /** What attendance sends for a day worked 09:00 to {@code checkOut}: to credit it, or as its corrected facts. */
    static PayrollIngestionRequest workedTo(Assignment a, LocalDate date, UUID attendanceId, LocalTime checkOut,
                                            Integer overtimeMinutes, boolean overtimeAllowed, Trial trial) {
        return CreditTestFixture.request(a, overtimeAllowed, trial, CreditTestFixture.worked(date, attendanceId,
                SHIFT_START, checkOut, false, overtimeMinutes, null, false));
    }

    /** The credited day's corrected facts: worked 09:00 to {@code checkOut} (no overtime, no trial). */
    static PayrollIngestionRequest correctedTo(Assignment a, Credited day, LocalTime checkOut) {
        return correctedTo(a, day, checkOut, null, false, Trial.NONE);
    }

    /** The credited day's corrected facts: worked 09:00 to {@code checkOut}, with this approved overtime. */
    static PayrollIngestionRequest correctedTo(Assignment a, Credited day, LocalTime checkOut, Integer overtimeMinutes,
                                               boolean overtimeAllowed, Trial trial) {
        return workedTo(a, day.date(), day.attendanceId(), checkOut, overtimeMinutes, overtimeAllowed, trial);
    }

    /** The credited day's corrected facts: the worker didn't come (the attendance row stays). */
    static PayrollIngestionRequest absentOn(Assignment a, Credited day) {
        return absentOn(a, day, Trial.NONE);
    }

    /** The same for a day of a vacancy with this trial (attendance sends the day's trial with its facts). */
    static PayrollIngestionRequest absentOn(Assignment a, Credited day, Trial trial) {
        return CreditTestFixture.request(a, false, trial, Day.absent(day.date(), false, day.attendanceId()));
    }

    // ================================================================================================ posting

    /** Posts the corrected day asked for by the test admin and approved by the second admin, with no change summary. */
    CorrectionResult post(PayrollIngestionRequest corrected) {
        return post(corrected, null, false);
    }

    /**
     * Reviews the corrected day (the preview) and posts it as a reviewer would: under a new approval of the day's
     * attendance row, asked for by the test admin and approved by the second admin (or by the test admin themselves when
     * {@code selfApproved}), with the fingerprint the preview returned and attendance's text of the change. Checks it
     * was a first posting of exactly what was reviewed.
     */
    CorrectionResult post(PayrollIngestionRequest corrected, String changeSummary, boolean selfApproved) {
        CorrectionPreview preview = corrections.previewCorrection(corrected);
        UUID approval = fx.correctionApproval(corrected.day().attendanceId());
        UUID checker = selfApproved ? fx.adminId() : fx.approverId();
        CorrectionResult result = corrections.correctDay(corrected, new CorrectionMeta(approval, REASON, fx.adminId(),
                checker, selfApproved, preview.fingerprint(), changeSummary));
        assertThat(result.alreadyPosted()).as("a first posting").isFalse();
        assertThat(result.payrollCorrectionId()).isNotNull();
        assertThat(result.posted().fingerprint()).as("posted what was reviewed").isEqualTo(preview.fingerprint());
        assertThat(result.correctionCreditIds()).as("one credit per change").hasSize(preview.corrections().size());
        return result;
    }

    /** The attendance decision a posting was made under, from its header. */
    UUID approvalOf(CorrectionResult result) {
        return jdbc.queryForObject("SELECT attendance_approval_id FROM payroll_correction WHERE id = ?", UUID.class,
                result.payrollCorrectionId());
    }

    /** The one correction of {@code originalId} a posting wrote. */
    CorrectionRow correctionOf(Assignment a, CorrectionResult result, UUID originalId) {
        List<CorrectionRow> found = fx.corrections(a.applicationId()).stream()
                .filter(r -> r.payrollCorrectionId().equals(result.payrollCorrectionId()))
                .filter(r -> r.correctsCreditId().equals(originalId))
                .toList();
        assertThat(found).as("the posting's correction of %s", originalId).hasSize(1);
        assertThat(result.correctionCreditIds()).contains(found.get(0).credit().id());
        return found.get(0);
    }

    /** The day's original credits (not its corrections). */
    List<CreditRow> originalsOn(Assignment a, LocalDate date) {
        return fx.credits(a.applicationId()).stream()
                .filter(c -> c.date().equals(date) && !"CORRECTION".equals(c.type()))
                .toList();
    }

    // ================================================================================================ reports

    /**
     * A month's sum as the reports show it (spec §9.1, {@code PayrollReportService}): rounded HALF_UP to 3 decimals,
     * then up to the paisa (so a negative sum rounds toward zero).
     */
    static BigDecimal monthFigure(BigDecimal sum) {
        return sum.setScale(3, RoundingMode.HALF_UP).setScale(2, RoundingMode.CEILING);
    }
}
