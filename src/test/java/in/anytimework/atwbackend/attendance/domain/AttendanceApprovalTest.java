package in.anytimework.atwbackend.attendance.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The rules {@link AttendanceApproval} keeps by itself (payroll redesign step 1h-2, plan §18 AL-2, AJ-13, AJ-14): what
 * each factory accepts and stores, and how one decision moves from PENDING to approved, self-approved, rejected or
 * cancelled. Also the small rules of {@link ApprovalSubject} and {@link ApprovalStatus} every decision relies on. Who
 * may decide, and how much may be approved, are the service's checks ({@code AttendanceApprovalServiceTest}); the
 * entity only guards its own shape. Since step 2a-2 (plan §18 AS-44, AS-56, AS-59) also a correction request: what
 * {@link AttendanceApproval#correction} keeps, the V84 shape it guards, and that billing day never approves one.
 * Pure Java: no Spring, no database.
 */
class AttendanceApprovalTest {

    private static final UUID DAY = UUID.randomUUID();
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID APPROVER = UUID.randomUUID();
    /** A manual entry's times: 09:00 and 18:30 IST on 1 December 2026. */
    private static final Instant CHECK_IN = Instant.parse("2026-12-01T03:30:00Z");
    private static final Instant CHECK_OUT = Instant.parse("2026-12-01T13:00:00Z");
    /** When the request was opened (20:00 IST), decided (10:00 IST the next morning), and something later still. */
    private static final Instant REQUESTED_AT = Instant.parse("2026-12-01T14:30:00Z");
    private static final Instant DECIDED_AT = Instant.parse("2026-12-02T04:30:00Z");
    private static final Instant LATER = Instant.parse("2026-12-02T06:30:00Z");
    /** The fingerprint of a correction's preview: 64 lower-case hexadecimal characters. */
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    /** A correction's facts: the manual entry's check-out moved to 19:00 IST. */
    private static final CorrectionFacts CORRECTED = new CorrectionFacts(null, CHECK_IN,
            Instant.parse("2026-12-01T13:30:00Z"), null, null, false);
    /** The day before the correction: present 09:00-18:30 IST, 30 minutes of overtime paid. */
    private static final CorrectionFacts PRIOR = CorrectionFacts.prior(AttendanceStatus.PRESENT, CHECK_IN, CHECK_OUT,
            null, 30);

    /** A pending decision of {@code subject}, opened by its own factory. */
    private static AttendanceApproval pending(ApprovalSubject subject) {
        return switch (subject) {
            case MANUAL_ENTRY -> AttendanceApproval.manualEntry(DAY, MAKER, CHECK_IN, CHECK_OUT, REQUESTED_AT);
            case OVERTIME -> AttendanceApproval.overtime(DAY, 90, MAKER, REQUESTED_AT);
            case UNITS -> AttendanceApproval.units(DAY, new BigDecimal("12.50"), MAKER, REQUESTED_AT);
            case CORRECTION -> correctionWith(CORRECTED);
            default -> AttendanceApproval.request(DAY, subject, null, REQUESTED_AT);
        };
    }

    /** A pending correction asking for {@code corrected}, with {@link #PRIOR} as the day before it. */
    private static AttendanceApproval correctionWith(CorrectionFacts corrected) {
        return AttendanceApproval.correction(DAY, MAKER, corrected, PRIOR, "The worker stayed until 19:00.",
                FINGERPRINT, new BigDecimal("88.888889"), new BigDecimal("80.000000"), REQUESTED_AT);
    }

    // ---- the factories ----------------------------------------------------------------------------------------

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"LATE_ARRIVAL", "NORMAL_DAY", "WEEK_OFF_WORK", "FORGOTTEN_CHECKOUT"})
    void request_opensAPendingCurrentDecision_withNoFigures(ApprovalSubject subject) {
        AttendanceApproval approval = AttendanceApproval.request(DAY, subject, MAKER, REQUESTED_AT);

        assertThat(approval.getAttendanceId()).isEqualTo(DAY);
        assertThat(approval.getSubject()).isEqualTo(subject);
        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(approval.getRequestedByAdminId()).isEqualTo(MAKER);
        assertThat(approval.getRequestedAt()).isEqualTo(REQUESTED_AT);
        assertThat(approval.isPending()).isTrue();
        assertThat(approval.isCurrent()).isTrue();
        assertThat(approval.getRequestedMinutes()).isNull();
        assertThat(approval.getRequestedUnits()).isNull();
        assertThat(approval.getEnteredCheckInAt()).isNull();
        assertThat(approval.getEnteredCheckOutAt()).isNull();
        assertThat(approval.getDecidedByAdminId()).isNull();
        assertThat(approval.getDecidedAt()).isNull();
        assertThat(approval.getRejectReason()).isNull();
        assertThat(approval.getSupersededAt()).isNull();
    }

    @Test
    void request_withoutAMaker_isAWorkersPunchOrTheSystemAsking() {
        AttendanceApproval approval = AttendanceApproval.request(DAY, ApprovalSubject.LATE_ARRIVAL, null, REQUESTED_AT);

        assertThat(approval.getRequestedByAdminId()).isNull();
        assertThat(approval.isPending()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"OVERTIME", "UNITS", "MANUAL_ENTRY", "CORRECTION"})
    void request_refusesTheSubjectsThatHaveTheirOwnFactory(ApprovalSubject subject) {
        assertThatThrownBy(() -> AttendanceApproval.request(DAY, subject, MAKER, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("has its own factory");
    }

    @Test
    void request_needsItsDayItsSubjectAndItsTime() {
        assertThatThrownBy(() -> AttendanceApproval.request(null, ApprovalSubject.NORMAL_DAY, null, REQUESTED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.request(DAY, null, null, REQUESTED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.request(DAY, ApprovalSubject.NORMAL_DAY, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void manualEntry_keepsTheTimesTheAdminEntered() {
        AttendanceApproval approval = AttendanceApproval.manualEntry(DAY, MAKER, CHECK_IN, CHECK_OUT, REQUESTED_AT);

        assertThat(approval.getSubject()).isEqualTo(ApprovalSubject.MANUAL_ENTRY);
        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(approval.getRequestedByAdminId()).isEqualTo(MAKER);
        assertThat(approval.getEnteredCheckInAt()).isEqualTo(CHECK_IN);
        assertThat(approval.getEnteredCheckOutAt()).isEqualTo(CHECK_OUT);
        assertThat(approval.getRequestedMinutes()).isNull();
        assertThat(approval.getRequestedUnits()).isNull();
    }

    @Test
    void manualEntry_mayHaveNoCheckOut_butAlwaysHasItsCheckIn() {
        AttendanceApproval approval = AttendanceApproval.manualEntry(DAY, MAKER, CHECK_IN, null, REQUESTED_AT);

        assertThat(approval.getEnteredCheckOutAt()).isNull();
        assertThatThrownBy(() -> AttendanceApproval.manualEntry(DAY, MAKER, null, CHECK_OUT, REQUESTED_AT))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void overtime_keepsTheMinutesRecorded() {
        AttendanceApproval approval = AttendanceApproval.overtime(DAY, 90, null, REQUESTED_AT);

        assertThat(approval.getSubject()).isEqualTo(ApprovalSubject.OVERTIME);
        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(approval.getRequestedMinutes()).isEqualTo(90);
        assertThat(approval.getApprovedMinutes()).isNull();
        assertThat(approval.getRequestedUnits()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -15})
    void overtime_refusesZeroOrNegativeMinutes(int minutes) {
        assertThatThrownBy(() -> AttendanceApproval.overtime(DAY, minutes, null, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than 0 minutes");
    }

    @Test
    void units_keepsTheUnitsRecorded_zeroIncluded() {
        AttendanceApproval approval = AttendanceApproval.units(DAY, new BigDecimal("12.50"), MAKER, REQUESTED_AT);
        AttendanceApproval none = AttendanceApproval.units(DAY, BigDecimal.ZERO, MAKER, REQUESTED_AT);

        assertThat(approval.getSubject()).isEqualTo(ApprovalSubject.UNITS);
        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(approval.getRequestedUnits()).isEqualByComparingTo("12.50");
        assertThat(approval.getApprovedUnits()).isNull();
        assertThat(approval.getRequestedMinutes()).isNull();
        assertThat(none.getRequestedUnits()).isEqualByComparingTo("0");
    }

    @Test
    void units_refusesNegativeOrMissingUnits() {
        assertThatThrownBy(() -> AttendanceApproval.units(DAY, new BigDecimal("-0.01"), MAKER, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0 or more");
        assertThatThrownBy(() -> AttendanceApproval.units(DAY, null, MAKER, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("0 or more");
    }

    // ---- self-approval ----------------------------------------------------------------------------------------

    @Test
    void selfApprove_approvesInTheMakersName_withAllTheMinutesRecorded() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);

        overtime.selfApprove(REQUESTED_AT);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(MAKER);
        assertThat(overtime.getDecidedAt()).isEqualTo(REQUESTED_AT);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        assertThat(overtime.getApprovedUnits()).isNull();
        assertThat(overtime.isPending()).isFalse();
        assertThat(overtime.isCurrent()).isTrue();
    }

    @Test
    void selfApprove_units_approvesAllTheUnitsRecorded() {
        AttendanceApproval units = pending(ApprovalSubject.UNITS);

        units.selfApprove(REQUESTED_AT);

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("12.50");
        assertThat(units.getApprovedMinutes()).isNull();
    }

    @Test
    void selfApprove_aManualEntry_hasNoFigureToApprove() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);

        entry.selfApprove(REQUESTED_AT);

        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(entry.getDecidedByAdminId()).isEqualTo(MAKER);
        assertThat(entry.getApprovedMinutes()).isNull();
        assertThat(entry.getApprovedUnits()).isNull();
    }

    @Test
    void selfApprove_isNeverAllowedForAForgottenCheckout() {
        AttendanceApproval flag = AttendanceApproval.request(DAY, ApprovalSubject.FORGOTTEN_CHECKOUT, MAKER, REQUESTED_AT);

        assertThatThrownBy(() -> flag.selfApprove(REQUESTED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("never self-approved");
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(flag.getDecidedAt()).isNull();
    }

    @Test
    void selfApprove_onlyAPendingDecision() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        entry.approve(APPROVER, DECIDED_AT, null, null);

        assertThatThrownBy(() -> entry.selfApprove(LATER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pending");
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(entry.getDecidedByAdminId()).isEqualTo(APPROVER);
    }

    // ---- system approval (billing day, plan §18 AL-7; step 1h-4) -------------------------------------------------

    @ParameterizedTest
    // A correction is never approved by the system (tested below).
    @EnumSource(value = ApprovalSubject.class, names = "CORRECTION", mode = EnumSource.Mode.EXCLUDE)
    void systemApprove_approvesAnySubjectAsRecorded_withNoAdmin(ApprovalSubject subject) {
        AttendanceApproval decision = pending(subject);

        decision.systemApprove(DECIDED_AT);

        assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.SYSTEM_APPROVED);
        assertThat(decision.getStatus().approved()).isTrue();
        assertThat(decision.getDecidedByAdminId()).isNull();
        assertThat(decision.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(decision.getApprovedMinutes()).isEqualTo(subject == ApprovalSubject.OVERTIME ? 90 : null);
        if (subject == ApprovalSubject.UNITS) {
            assertThat(decision.getApprovedUnits()).isEqualByComparingTo("12.50");
        } else {
            assertThat(decision.getApprovedUnits()).isNull();
        }
        assertThat(decision.isCurrent()).isTrue();
    }

    @Test
    void systemApprove_onlyAPendingDecision() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        entry.approve(APPROVER, DECIDED_AT, null, null);

        assertThatThrownBy(() -> entry.systemApprove(LATER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("pending");
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(entry.getDecidedByAdminId()).isEqualTo(APPROVER);
    }

    // ---- approve ----------------------------------------------------------------------------------------------

    @Test
    void approve_overtime_keepsTheMinutesApproved() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);

        overtime.approve(APPROVER, DECIDED_AT, 60, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(APPROVER);
        assertThat(overtime.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(60);
        assertThat(overtime.getRequestedMinutes()).isEqualTo(90);
        assertThat(overtime.getApprovedUnits()).isNull();
        assertThat(overtime.isCurrent()).isTrue();
    }

    @Test
    void approve_overtime_needsTheMinutesApproved() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);

        assertThatThrownBy(() -> overtime.approve(APPROVER, DECIDED_AT, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void approve_units_keepsTheUnitsApproved() {
        AttendanceApproval units = pending(ApprovalSubject.UNITS);

        units.approve(APPROVER, DECIDED_AT, null, new BigDecimal("10.00"));

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("10.00");
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("12.50");
        assertThat(units.getApprovedMinutes()).isNull();
    }

    @Test
    void approve_units_needsTheUnitsApproved() {
        AttendanceApproval units = pending(ApprovalSubject.UNITS);

        assertThatThrownBy(() -> units.approve(APPROVER, DECIDED_AT, null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @ParameterizedTest
    @EnumSource(value = ApprovalSubject.class, names = {"MANUAL_ENTRY", "FORGOTTEN_CHECKOUT", "LATE_ARRIVAL", "NORMAL_DAY",
            "WEEK_OFF_WORK", "CORRECTION"})
    void approve_aSubjectWithoutAFigure_keepsNoApprovedFigure(ApprovalSubject subject) {
        // The service refuses a figure that doesn't belong to the subject (400) before calling this; the entity only
        // keeps the figures its subject has.
        AttendanceApproval approval = pending(subject);

        approval.approve(APPROVER, DECIDED_AT, 60, new BigDecimal("3"));

        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(approval.getDecidedByAdminId()).isEqualTo(APPROVER);
        assertThat(approval.getApprovedMinutes()).isNull();
        assertThat(approval.getApprovedUnits()).isNull();
    }

    @Test
    void approve_keepsOnlyTheFigureOfItsOwnSubject() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);
        AttendanceApproval units = pending(ApprovalSubject.UNITS);

        overtime.approve(APPROVER, DECIDED_AT, 60, new BigDecimal("3"));
        units.approve(APPROVER, DECIDED_AT, 60, new BigDecimal("3"));

        assertThat(overtime.getApprovedUnits()).isNull();
        assertThat(units.getApprovedMinutes()).isNull();
    }

    @Test
    void approve_needsTheApprover() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThatThrownBy(() -> late.approve(null, DECIDED_AT, null, null))
                .isInstanceOf(NullPointerException.class);
        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void approve_onlyAPendingDecision() {
        AttendanceApproval rejected = pending(ApprovalSubject.NORMAL_DAY);
        rejected.reject(APPROVER, DECIDED_AT, "Not on the company's list.");
        AttendanceApproval approved = pending(ApprovalSubject.NORMAL_DAY);
        approved.approve(APPROVER, DECIDED_AT, null, null);

        assertThatThrownBy(() -> rejected.approve(APPROVER, LATER, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REJECTED");
        assertThatThrownBy(() -> approved.approve(APPROVER, LATER, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("APPROVED");
        assertThat(rejected.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(approved.getDecidedAt()).isEqualTo(DECIDED_AT);
    }

    // ---- reject -----------------------------------------------------------------------------------------------

    @Test
    void reject_keepsTheReasonWithoutTheSurroundingSpaces() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);

        overtime.reject(APPROVER, DECIDED_AT, "  The company did not ask for overtime.  ");

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(overtime.getRejectReason()).isEqualTo("The company did not ask for overtime.");
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(APPROVER);
        assertThat(overtime.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(overtime.getApprovedMinutes()).isNull();
        assertThat(overtime.isCurrent()).isTrue();
    }

    @Test
    void reject_units_approvesNoUnits() {
        AttendanceApproval units = pending(ApprovalSubject.UNITS);

        units.reject(APPROVER, DECIDED_AT, "The count doesn't match the company's sheet.");

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(units.getApprovedUnits()).isNull();
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("12.50");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void reject_needsAReason(String reason) {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThatThrownBy(() -> late.reject(APPROVER, DECIDED_AT, reason))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");
        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(late.getDecidedAt()).isNull();
    }

    @Test
    void reject_isRefusedForAForgottenCheckout() {
        AttendanceApproval flag = AttendanceApproval.request(DAY, ApprovalSubject.FORGOTTEN_CHECKOUT, null, REQUESTED_AT);

        assertThatThrownBy(() -> flag.reject(APPROVER, DECIDED_AT, "The worker left early."))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("can't be rejected");
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void reject_needsTheApprover() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThatThrownBy(() -> late.reject(null, DECIDED_AT, "Came late without telling anyone."))
                .isInstanceOf(NullPointerException.class);
        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.PENDING);
    }

    @Test
    void reject_onlyAPendingDecision() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        entry.selfApprove(REQUESTED_AT);

        assertThatThrownBy(() -> entry.reject(APPROVER, DECIDED_AT, "Entered by mistake."))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SELF_APPROVED");
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(entry.getRejectReason()).isNull();
    }

    // ---- supersede --------------------------------------------------------------------------------------------

    @Test
    void supersede_cancelsAPendingDecision() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);

        overtime.supersede(LATER);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
        assertThat(overtime.getSupersededAt()).isEqualTo(LATER);
        assertThat(overtime.getDecidedAt()).isEqualTo(LATER);
        assertThat(overtime.getDecidedByAdminId()).isNull();
        assertThat(overtime.getApprovedMinutes()).isNull();
        assertThat(overtime.isPending()).isFalse();
        assertThat(overtime.isCurrent()).isFalse();
    }

    @Test
    void supersede_keepsADecidedDecisionAsHistory() {
        AttendanceApproval units = pending(ApprovalSubject.UNITS);
        units.approve(APPROVER, DECIDED_AT, null, new BigDecimal("10.00"));

        units.supersede(LATER);

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("10.00");
        assertThat(units.getDecidedByAdminId()).isEqualTo(APPROVER);
        assertThat(units.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(units.getSupersededAt()).isEqualTo(LATER);
        assertThat(units.isCurrent()).isFalse();
    }

    @Test
    void supersede_aRejectedDecision_keepsItsReason() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);
        late.reject(APPROVER, DECIDED_AT, "Came late without telling anyone.");

        late.supersede(LATER);

        assertThat(late.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(late.getRejectReason()).isEqualTo("Came late without telling anyone.");
        assertThat(late.getSupersededAt()).isEqualTo(LATER);
    }

    @Test
    void supersede_twice_keepsTheFirstTime() {
        AttendanceApproval overtime = pending(ApprovalSubject.OVERTIME);
        overtime.supersede(DECIDED_AT);

        overtime.supersede(LATER);

        assertThat(overtime.getSupersededAt()).isEqualTo(DECIDED_AT);
        assertThat(overtime.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
    }

    @Test
    void aSupersededDecision_canNoLongerBeDecided() {
        AttendanceApproval entry = pending(ApprovalSubject.MANUAL_ENTRY);
        entry.supersede(DECIDED_AT);

        assertThatThrownBy(() -> entry.approve(APPROVER, LATER, null, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> entry.reject(APPROVER, LATER, "Entered by mistake."))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> entry.selfApprove(LATER))
                .isInstanceOf(IllegalStateException.class);
        assertThat(entry.getStatus()).isEqualTo(ApprovalStatus.CANCELLED);
    }

    // ---- correction requests (payroll redesign step 2a-2, plan §18 AS-44, AS-56, AS-59) -------------------------

    @Test
    void correction_keepsTheReasonTheFactsAndThePreview_andNoFigure() {
        AttendanceApproval approval = AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR,
                "  The worker stayed until 19:00.  ", FINGERPRINT, new BigDecimal("88.888889"),
                new BigDecimal("80.000000"), REQUESTED_AT);

        assertThat(approval.getSubject()).isEqualTo(ApprovalSubject.CORRECTION);
        assertThat(approval.isCorrection()).isTrue();
        assertThat(approval.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(approval.isCurrent()).isTrue();
        assertThat(approval.getRequestedByAdminId()).isEqualTo(MAKER);
        assertThat(approval.getRequestedAt()).isEqualTo(REQUESTED_AT);
        assertThat(approval.getRequestReason()).isEqualTo("The worker stayed until 19:00.");
        assertThat(approval.correctedFacts()).isEqualTo(CORRECTED);
        assertThat(approval.priorFacts()).isEqualTo(PRIOR);
        assertThat(approval.isMarksAbsent()).isFalse();
        assertThat(approval.getPriorStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(approval.getPriorOvertimeMinutes()).isEqualTo(30);
        assertThat(approval.getPreviewFingerprint()).isEqualTo(FINGERPRINT);
        assertThat(approval.getPreviewGrossChange()).isEqualByComparingTo("88.888889");
        assertThat(approval.getPreviewNetChange()).isEqualByComparingTo("80");
        // V84: a correction never uses the figure columns.
        assertThat(approval.getRequestedMinutes()).isNull();
        assertThat(approval.getRequestedUnits()).isNull();
        assertThat(approval.getEnteredCheckInAt()).isNull();
        assertThat(approval.getEnteredCheckOutAt()).isNull();
    }

    @Test
    void correction_toAbsent_keepsNoFacts_andAPriorAbsenceFollowsFromItsStatus() {
        // The corrected status is worked out at approval, and the prior "absent" from the prior status: both ignored.
        CorrectionFacts toAbsent = new CorrectionFacts(AttendanceStatus.ABSENT_UNEXCUSED, null, null, null, null, true);
        CorrectionFacts priorAbsence = new CorrectionFacts(AttendanceStatus.ABSENT_EXCUSED, null, null, null, null,
                false);

        AttendanceApproval absent = correctionWith(toAbsent);
        AttendanceApproval worked = AttendanceApproval.correction(DAY, MAKER, CORRECTED, priorAbsence,
                "The worker was at work.", FINGERPRINT, BigDecimal.TEN, BigDecimal.TEN, REQUESTED_AT);

        assertThat(absent.isMarksAbsent()).isTrue();
        assertThat(absent.correctedFacts()).isEqualTo(new CorrectionFacts(null, null, null, null, null, true));
        assertThat(worked.priorFacts().status()).isEqualTo(AttendanceStatus.ABSENT_EXCUSED);
        assertThat(worked.priorFacts().absent()).isTrue();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void correction_needsAReason(String reason) {
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, reason, FINGERPRINT,
                BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reason");
    }

    @Test
    void correction_keepsAReasonOfUpTo500Characters() {
        assertThat(AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "x".repeat(500), FINGERPRINT,
                BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT).getRequestReason()).hasSize(500);
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "x".repeat(501),
                FINGERPRINT, BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("500");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF",
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcde", "not-a-fingerprint"})
    void correction_needsTheFingerprintOfThePreview(String fingerprint) {
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "A reason.", fingerprint,
                BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fingerprint");
    }

    @Test
    void correction_keepsTheShapeOfTheFacts_asV84Does() {
        Instant later = CHECK_OUT;
        // A day corrected to absent carries no time, units or minutes (0 minutes is still a value).
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, CHECK_IN, null, null, null, true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, null, null, BigDecimal.ONE, null, true)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, null, null, null, 0, true)))
                .isInstanceOf(IllegalArgumentException.class);
        // A worked day has both times, the check-out after the check-in.
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, CHECK_IN, null, null, null, false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, CHECK_IN, CHECK_IN, null, null, false)))
                .isInstanceOf(IllegalArgumentException.class);
        // Units and minutes are 0 or more.
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, CHECK_IN, later, new BigDecimal("-0.50"),
                null, false))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> correctionWith(new CorrectionFacts(null, CHECK_IN, later, null, -1, false)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(correctionWith(new CorrectionFacts(null, CHECK_IN, later, BigDecimal.ZERO, 0, false))
                .correctedFacts().overtimeMinutes()).isZero();
    }

    @Test
    void correction_needsItsFactsThePriorStatusAndBothAmounts() {
        CorrectionFacts noStatus = new CorrectionFacts(null, CHECK_IN, CHECK_OUT, null, null, false);

        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, null, PRIOR, "A reason.", FINGERPRINT,
                BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, noStatus, "A reason.",
                FINGERPRINT, BigDecimal.ONE, BigDecimal.ONE, REQUESTED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "A reason.", FINGERPRINT,
                null, BigDecimal.ONE, REQUESTED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "A reason.", FINGERPRINT,
                BigDecimal.ONE, null, REQUESTED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "A reason.", FINGERPRINT,
                BigDecimal.ONE, BigDecimal.ONE, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void correction_withoutATime_isOpenedNow() {
        Instant before = Instant.now();

        AttendanceApproval approval = AttendanceApproval.correction(DAY, MAKER, CORRECTED, PRIOR, "A reason.",
                FINGERPRINT, BigDecimal.ONE, BigDecimal.ONE);

        assertThat(approval.getRequestedAt()).isBetween(before, Instant.now());
    }

    @Test
    void selfApprove_aCorrection_approvesInTheMakersName_withNoFigure() {
        AttendanceApproval correction = correctionWith(CORRECTED);

        correction.selfApprove(DECIDED_AT);

        assertThat(correction.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(correction.getDecidedByAdminId()).isEqualTo(MAKER);
        assertThat(correction.getDecidedAt()).isEqualTo(DECIDED_AT);
        assertThat(correction.getApprovedMinutes()).isNull();
        assertThat(correction.getApprovedUnits()).isNull();
        assertThat(correction.correctedFacts()).isEqualTo(CORRECTED);
    }

    @Test
    void reject_aCorrection_keepsTheCheckersReason_andTheFacts() {
        AttendanceApproval correction = correctionWith(CORRECTED);

        correction.reject(APPROVER, DECIDED_AT, " The 18:30 check-out was right. ");

        assertThat(correction.getStatus()).isEqualTo(ApprovalStatus.REJECTED);
        assertThat(correction.getRejectReason()).isEqualTo("The 18:30 check-out was right.");
        assertThat(correction.getRequestReason()).isEqualTo("The worker stayed until 19:00.");
        assertThat(correction.priorFacts()).isEqualTo(PRIOR);
    }

    @Test
    void systemApprove_aCorrection_isRefused_andLeavesItPending() {
        // Billing day never approves a correction (AS-17): its day is already paid, and a person reviews the amounts.
        AttendanceApproval correction = correctionWith(CORRECTED);

        assertThatThrownBy(() -> correction.systemApprove(DECIDED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A CORRECTION request is never approved by the system");
        assertThat(correction.isPending()).isTrue();
        assertThat(correction.getDecidedAt()).isNull();
    }

    @Test
    void theCorrectionFacts_belongToACorrectionOnly() {
        AttendanceApproval late = pending(ApprovalSubject.LATE_ARRIVAL);

        assertThat(late.isCorrection()).isFalse();
        assertThat(late.correctedFacts()).isNull();
        assertThat(late.priorFacts()).isNull();
        assertThat(late.isMarksAbsent()).isFalse();
    }

    @Test
    void anAbsence_isExcusedOrUnexcused_neverAnUnworkedWeekOff() {
        assertThat(Arrays.stream(AttendanceStatus.values()).filter(CorrectionFacts::isAbsence))
                .containsExactlyInAnyOrder(AttendanceStatus.ABSENT_EXCUSED, AttendanceStatus.ABSENT_UNEXCUSED);
    }

    // ---- the subjects and the statuses ------------------------------------------------------------------------

    @Test
    void onlyTheDecisionsAboutTheDayItself_holdTheDay() {
        assertThat(Arrays.stream(ApprovalSubject.values()).filter(ApprovalSubject::holdsDay))
                .containsExactly(ApprovalSubject.MANUAL_ENTRY, ApprovalSubject.FORGOTTEN_CHECKOUT,
                        ApprovalSubject.LATE_ARRIVAL, ApprovalSubject.NORMAL_DAY);
    }

    @Test
    void everySubjectButAForgottenCheckout_mayBeRejected() {
        assertThat(Arrays.stream(ApprovalSubject.values()).filter(subject -> !subject.rejectable()))
                .containsExactly(ApprovalSubject.FORGOTTEN_CHECKOUT);
    }

    @Test
    void approvedBySomeoneOrTheSystem_letsTheItemBePaid() {
        assertThat(Arrays.stream(ApprovalStatus.values()).filter(ApprovalStatus::approved))
                .containsExactly(ApprovalStatus.APPROVED, ApprovalStatus.SELF_APPROVED, ApprovalStatus.SYSTEM_APPROVED);
    }
}
