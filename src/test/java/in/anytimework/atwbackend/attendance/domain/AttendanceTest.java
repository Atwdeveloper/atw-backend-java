package in.anytimework.atwbackend.attendance.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guard {@link Attendance#rejectManualEntry} keeps by itself (payroll redesign step 1h-2, plan §18 AN-2, AO-17): a
 * rejected manual entry makes the day an absence, but never on a day whose check-out was face-verified - that punch
 * proves the worker was there and would be lost. {@code AttendanceApprovalService} refuses such a rejection first, with
 * a message for the admin ({@code AttendanceApprovalServiceTest}); the entity refuses it again should any caller skip
 * that check. Step 1h-3 (plan §18 AP-3): on a week-off the rejected entry makes an unworked week-off
 * ({@link AttendanceStatus#WEEK_OFF}) instead, under the same guard. Pure Java: no Spring, no database.
 */
class AttendanceTest {

    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final UUID ADMIN = UUID.randomUUID();
    private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
    /** The check-in an admin entered, 09:00 IST on 1 December 2026, and the check-out, 18:30 IST. */
    private static final Instant CHECK_IN = Instant.parse("2026-12-01T03:30:00Z");
    private static final Instant CHECK_OUT = Instant.parse("2026-12-01T13:00:00Z");

    /** A day entered by hand without a check-out, then checked out by face with 30 minutes of overtime. */
    private static Attendance enteredThenCheckedOutByFace() {
        Attendance day = new Attendance(ASSIGNMENT, DAY, CHECK_IN, null, null, ADMIN, false);
        day.recordCheckOut(CHECK_OUT, null, null, false, "device-1", true, 0.97, 30);
        return day;
    }

    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"ABSENT_EXCUSED", "ABSENT_UNEXCUSED", "WEEK_OFF"})
    void rejectManualEntry_onADayWithAFaceVerifiedCheckOut_isRefused_andChangesNothing(AttendanceStatus outcome) {
        Attendance day = enteredThenCheckedOutByFace();

        assertThatThrownBy(() -> day.rejectManualEntry(outcome))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("A day with a face-verified check-out can't lose it to a rejected manual entry");

        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(day.getCheckInAt()).isEqualTo(CHECK_IN);
        assertThat(day.getCheckOutAt()).isEqualTo(CHECK_OUT);
        assertThat(day.getCheckOutFaceVerified()).isTrue();
        assertThat(day.getCheckOutFaceScore()).isEqualTo(0.97);
        assertThat(day.getOvertimeMinutes()).isEqualTo(30);
    }

    @ParameterizedTest
    @EnumSource(value = AttendanceStatus.class, names = {"PRESENT", "ON_LEAVE_PAID"})
    void rejectManualEntry_toAStatusThatIsNeitherAnAbsenceNorAWeekOff_isRefusedBeforeTheFaceCheck(AttendanceStatus status) {
        // The argument is checked first, so a wrong call reads as one whatever the day holds.
        Attendance day = enteredThenCheckedOutByFace();

        assertThatThrownBy(() -> day.rejectManualEntry(status))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A rejected manual entry becomes an absence or a week-off, not " + status);
        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.PRESENT);
        assertThat(day.getCheckOutAt()).isEqualTo(CHECK_OUT);
    }

    @Test
    void rejectManualEntry_withACheckOutEnteredByHand_makesTheDayAnAbsence() {
        // The guard is about a face punch only: a check-out an admin typed in proves nothing, so the day loses its
        // times, overtime and units as usual, and stays a MANUAL row (where it came from).
        Attendance day = new Attendance(ASSIGNMENT, DAY, CHECK_IN, CHECK_OUT, 30, ADMIN, false);
        day.recordUnitsCompleted(new BigDecimal("12.50"), ADMIN);

        day.rejectManualEntry(AttendanceStatus.ABSENT_UNEXCUSED);

        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.ABSENT_UNEXCUSED);
        assertThat(day.getCheckInAt()).isNull();
        assertThat(day.getCheckOutAt()).isNull();
        assertThat(day.getOvertimeMinutes()).isNull();
        assertThat(day.getUnitsCompleted()).isNull();
        assertThat(day.getUnitsRecordedByAdminId()).isNull();
        assertThat(day.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
    }

    @Test
    void rejectManualEntry_onAWeekOff_makesAnUnworkedWeekOff_neverAnAbsence() {
        // Plan §18 AP-3: Sunday 6 December 2026, a week-off, entered by hand and rejected. The day loses its times,
        // overtime and units exactly as an absence would, but stays a week-off (it pays like one with no row), and
        // keeps its forgotten check-out mark (AO-5).
        LocalDate sunday = LocalDate.of(2026, 12, 6);
        Attendance day = new Attendance(ASSIGNMENT, sunday, Instant.parse("2026-12-06T03:30:00Z"), null, null, ADMIN,
                false);
        day.markForgottenCheckout(Instant.parse("2026-12-06T12:30:00Z"));
        day.recordUnitsCompleted(new BigDecimal("8"), ADMIN);

        day.rejectManualEntry(AttendanceStatus.WEEK_OFF);

        assertThat(day.getStatus()).isEqualTo(AttendanceStatus.WEEK_OFF);
        assertThat(day.getCheckInAt()).isNull();
        assertThat(day.getCheckOutAt()).isNull();
        assertThat(day.getOvertimeMinutes()).isNull();
        assertThat(day.getUnitsCompleted()).isNull();
        assertThat(day.getUnitsRecordedByAdminId()).isNull();
        assertThat(day.getEntryMethod()).isEqualTo(EntryMethod.MANUAL);
        assertThat(day.isCheckOutPrefilled()).isTrue();
        assertThat(day.getAttendanceDate()).isEqualTo(sunday);
    }
}
