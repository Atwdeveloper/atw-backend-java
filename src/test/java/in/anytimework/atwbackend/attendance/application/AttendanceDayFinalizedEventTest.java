package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pure unit tests for {@link AttendanceDayFinalizedEvent} (payroll redesign step 1h-3, plan §18 AP-4): what
 * {@code of()} takes from the day, the fresh id each event gets (two events of one day are never equal, so the
 * event registry never mistakes one publication for another), and the stored form the registry keeps in
 * {@code event_publication} (its class name and its JSON) read back unchanged.
 */
class AttendanceDayFinalizedEventTest {

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final LocalDate tuesday = LocalDate.of(2026, 12, 1);

    /** A saved day of the assignment (with the id the database gave it); what it says doesn't matter to the event. */
    private Attendance savedDay() {
        Attendance day = new Attendance(vacancyApplicationId, tuesday, AttendanceStatus.ABSENT_UNEXCUSED);
        ReflectionTestUtils.setField(day, "id", UUID.randomUUID());
        return day;
    }

    @Test
    void of_carriesTheDaysId_itsAssignment_andItsDate() {
        Attendance day = savedDay();

        AttendanceDayFinalizedEvent event = AttendanceDayFinalizedEvent.of(day);

        assertThat(event.attendanceId()).isEqualTo(day.getId());
        assertThat(event.vacancyApplicationId()).isEqualTo(vacancyApplicationId);
        assertThat(event.attendanceDate()).isEqualTo(tuesday);
        assertThat(event.eventId()).isNotNull();
    }

    @Test
    void of_givesEveryEventAFreshId_soTwoEventsOfOneDayAreNeverEqual() {
        Attendance day = savedDay();

        AttendanceDayFinalizedEvent first = AttendanceDayFinalizedEvent.of(day);
        AttendanceDayFinalizedEvent second = AttendanceDayFinalizedEvent.of(day);

        assertThat(first.eventId()).isNotEqualTo(second.eventId());
        assertThat(first).isNotEqualTo(second);
        assertThat(second.attendanceId()).isEqualTo(first.attendanceId());
    }

    @Test
    void everyField_isRequired() {
        UUID someId = UUID.randomUUID();

        assertThatThrownBy(() -> new AttendanceDayFinalizedEvent(null, someId, someId, tuesday))
                .isInstanceOf(NullPointerException.class).hasMessage("eventId");
        assertThatThrownBy(() -> new AttendanceDayFinalizedEvent(someId, null, someId, tuesday))
                .isInstanceOf(NullPointerException.class).hasMessage("attendanceId");
        assertThatThrownBy(() -> new AttendanceDayFinalizedEvent(someId, someId, null, tuesday))
                .isInstanceOf(NullPointerException.class).hasMessage("vacancyApplicationId");
        assertThatThrownBy(() -> new AttendanceDayFinalizedEvent(someId, someId, someId, null))
                .isInstanceOf(NullPointerException.class).hasMessage("attendanceDate");
        // A day not saved yet has no id: there is nothing to credit by.
        assertThatThrownBy(() -> AttendanceDayFinalizedEvent.of(
                new Attendance(vacancyApplicationId, tuesday, AttendanceStatus.ABSENT_UNEXCUSED)))
                .isInstanceOf(NullPointerException.class);
    }

    /**
     * The registry stores the class name in {@code event_type} and the event as JSON in {@code serialized_event}: the
     * name is pinned (renaming or moving the class orphans the publications still outstanding), and the JSON reads
     * back into an equal event.
     */
    @Test
    void theStoredForm_theClassNameAndTheJson_readsBackUnchanged() {
        AttendanceDayFinalizedEvent event = AttendanceDayFinalizedEvent.of(savedDay());
        JsonMapper json = new JsonMapper();

        String stored = json.writeValueAsString(event);

        assertThat(AttendanceDayFinalizedEvent.class.getName())
                .isEqualTo("in.anytimework.atwbackend.attendance.application.AttendanceDayFinalizedEvent");
        assertThat(json.readValue(stored, AttendanceDayFinalizedEvent.class)).isEqualTo(event);
    }
}
