package in.anytimework.atwbackend.attendance.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AttendanceApproval#selfApprove(Instant, Integer, BigDecimal)}, the self-approval with figures (payroll
 * redesign step 2a-2, plan §18 AS-55): a correction its maker self-approves writes its decided OVERTIME and UNITS rows
 * SELF_APPROVED, and a Manual mode correction may approve fewer overtime minutes than the corrected times record. The
 * figure must lie within what was recorded (1 to the recorded minutes, 0 to the recorded units, as V78's checks need),
 * every input is checked before anything changes, a forgotten check-out is never self-approved, and only a current
 * pending decision can be decided. The figure-less {@link AttendanceApproval#selfApprove(Instant)} is covered by
 * {@code AttendanceApprovalTest}. Pure Java: no Spring, no database.
 */
class AttendanceApprovalSelfApproveFiguresTest {

    private static final UUID DAY = UUID.randomUUID();
    private static final UUID MAKER = UUID.randomUUID();
    private static final UUID APPROVER = UUID.randomUUID();
    /** When the correction wrote the decision (20:00 IST on 5 Oct 2026), and a moment later. */
    private static final Instant AT = Instant.parse("2026-10-05T14:30:00Z");
    private static final Instant LATER = Instant.parse("2026-10-05T15:30:00Z");

    /** An OVERTIME decision for the 120 minutes the corrected times record (09:00-20:00 on a 09:00-18:00 shift). */
    private static AttendanceApproval overtimeOf120() {
        return AttendanceApproval.overtime(DAY, 120, MAKER, AT);
    }

    /** A UNITS decision for 44 units recorded. */
    private static AttendanceApproval unitsOf44() {
        return AttendanceApproval.units(DAY, new BigDecimal("44"), MAKER, AT);
    }

    // ---- overtime ----------------------------------------------------------------------------------------------

    @Test
    void overtimeSelfApprovedForFewerMinutes_isSelfApprovedByTheMaker_forThoseMinutes() {
        AttendanceApproval overtime = overtimeOf120();

        overtime.selfApprove(AT, 60, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(overtime.getDecidedByAdminId()).as("the maker decides a self-approved row").isEqualTo(MAKER);
        assertThat(overtime.getDecidedAt()).isEqualTo(AT);
        assertThat(overtime.getRequestedMinutes()).as("the recorded minutes stay as recorded").isEqualTo(120);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(60);
        assertThat(overtime.getApprovedUnits()).isNull();
        assertThat(overtime.isPending()).isFalse();
        assertThat(overtime.isCurrent()).isTrue();
    }

    @Test
    void overtimeSelfApprovedForAllTheMinutes_isTheUpperBound() {
        AttendanceApproval overtime = overtimeOf120();

        overtime.selfApprove(AT, 120, null);

        assertThat(overtime.getApprovedMinutes()).isEqualTo(120);
    }

    @Test
    void overtimeSelfApprovedForOneMinute_isTheLowerBound() {
        AttendanceApproval overtime = overtimeOf120();

        overtime.selfApprove(AT, 1, null);

        assertThat(overtime.getApprovedMinutes()).isEqualTo(1);
    }

    @Test
    void overtimeSelfApprovedWithoutMinutes_approvesAllTheMinutesRecorded() {
        AttendanceApproval overtime = overtimeOf120();

        overtime.selfApprove(AT, null, null);

        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(120);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -5, 121})
    void overtimeMinutesOutsideOneToTheRecorded_areRefused_andLeaveTheDecisionPending(int minutes) {
        AttendanceApproval overtime = overtimeOf120();

        assertThatThrownBy(() -> overtime.selfApprove(AT, minutes, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Overtime can be self-approved for 1 to 120 minutes, not " + minutes);
        assertThat(overtime.getStatus()).as("checked before anything changes").isEqualTo(ApprovalStatus.PENDING);
        assertThat(overtime.getApprovedMinutes()).isNull();
        assertThat(overtime.getDecidedByAdminId()).isNull();
        assertThat(overtime.getDecidedAt()).isNull();
    }

    @Test
    void unitsSentWithAnOvertimeDecision_areIgnored() {
        AttendanceApproval overtime = overtimeOf120();

        overtime.selfApprove(AT, 90, new BigDecimal("5"));

        assertThat(overtime.getApprovedMinutes()).isEqualTo(90);
        assertThat(overtime.getApprovedUnits()).as("an overtime decision has no units").isNull();
    }

    // ---- units -------------------------------------------------------------------------------------------------

    @Test
    void unitsSelfApprovedForFewerUnits_isSelfApprovedByTheMaker_forThoseUnits() {
        AttendanceApproval units = unitsOf44();

        units.selfApprove(AT, null, new BigDecimal("40"));

        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.SELF_APPROVED);
        assertThat(units.getDecidedByAdminId()).isEqualTo(MAKER);
        assertThat(units.getRequestedUnits()).isEqualByComparingTo("44");
        assertThat(units.getApprovedUnits()).isEqualByComparingTo("40");
        assertThat(units.getApprovedMinutes()).isNull();
    }

    @Test
    void unitsSelfApprovedForZeroOrAllTheUnits_areTheBounds() {
        AttendanceApproval none = unitsOf44();
        AttendanceApproval all = unitsOf44();

        none.selfApprove(AT, null, BigDecimal.ZERO);
        all.selfApprove(AT, null, new BigDecimal("44.00"));

        assertThat(none.getApprovedUnits()).isEqualByComparingTo("0");
        assertThat(all.getApprovedUnits()).isEqualByComparingTo("44");
    }

    @Test
    void unitsSelfApprovedWithoutUnits_approvesAllTheUnitsRecorded() {
        AttendanceApproval units = unitsOf44();

        units.selfApprove(AT, null, null);

        assertThat(units.getApprovedUnits()).isEqualByComparingTo("44");
    }

    @ParameterizedTest
    @ValueSource(strings = {"45", "44.01", "-1"})
    void unitsOutsideZeroToTheRecorded_areRefused_andLeaveTheDecisionPending(String sent) {
        AttendanceApproval units = unitsOf44();

        assertThatThrownBy(() -> units.selfApprove(AT, null, new BigDecimal(sent)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Units can be self-approved for 0 to 44, not " + sent);
        assertThat(units.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(units.getApprovedUnits()).isNull();
        assertThat(units.getDecidedAt()).isNull();
    }

    @Test
    void minutesSentWithAUnitsDecision_areIgnored() {
        AttendanceApproval units = unitsOf44();

        units.selfApprove(AT, 30, new BigDecimal("42"));

        assertThat(units.getApprovedUnits()).isEqualByComparingTo("42");
        assertThat(units.getApprovedMinutes()).as("a units decision has no minutes").isNull();
    }

    // ---- what is never self-approved ---------------------------------------------------------------------------

    @Test
    void aForgottenCheckout_isNeverSelfApproved_withFiguresEither() {
        AttendanceApproval flag = AttendanceApproval.request(DAY, ApprovalSubject.FORGOTTEN_CHECKOUT, null, AT);

        assertThatThrownBy(() -> flag.selfApprove(AT, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A forgotten check-out is never self-approved");
        assertThat(flag.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(flag.getDecidedAt()).isNull();
    }

    @Test
    void aDecisionAlreadyDecided_isNotSelfApprovedAgain() {
        AttendanceApproval overtime = overtimeOf120();
        overtime.approve(APPROVER, AT, 120, null);

        assertThatThrownBy(() -> overtime.selfApprove(LATER, 60, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only a current, pending decision can be decided (this one is APPROVED)");
        assertThat(overtime.getStatus()).isEqualTo(ApprovalStatus.APPROVED);
        assertThat(overtime.getDecidedByAdminId()).isEqualTo(APPROVER);
        assertThat(overtime.getApprovedMinutes()).isEqualTo(120);
    }

    @Test
    void aSupersededDecision_isNotSelfApproved() {
        AttendanceApproval overtime = overtimeOf120();
        overtime.supersede(LATER);

        assertThatThrownBy(() -> overtime.selfApprove(LATER, 60, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Only a current, pending decision can be decided (this one is CANCELLED)");
        assertThat(overtime.getApprovedMinutes()).isNull();
    }
}
