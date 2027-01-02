package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link VacancyAssignmentEndedListener} (plan §18 AO-Q3): it hands the ended assignment to
 * {@link AttendanceService#flagForgottenCheckouts} once, and rethrows a failure so Spring Modulith keeps the event
 * publication incomplete (it is delivered again on the next restart). The delivery itself (after the ending commits,
 * asynchronously) is covered by {@code VacancyAssignmentEndedFlowIntegrationTest}.
 */
class VacancyAssignmentEndedListenerTest {

    private final AttendanceService attendanceService = mock(AttendanceService.class);
    private final VacancyAssignmentEndedListener listener = new VacancyAssignmentEndedListener(attendanceService);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final VacancyAssignmentEndedEvent event = new VacancyAssignmentEndedEvent(vacancyApplicationId,
            AssignmentEndedReason.COMPANY_REMOVAL, Instant.parse("2026-12-01T08:30:00Z"));

    @Test
    void on_flagsTheEndedAssignmentsOpenDays_once() {
        when(attendanceService.flagForgottenCheckouts(vacancyApplicationId)).thenReturn(1);

        listener.on(event);

        verify(attendanceService).flagForgottenCheckouts(vacancyApplicationId);
        verifyNoMoreInteractions(attendanceService);
    }

    @Test
    void on_withNothingToFlag_isDoneQuietly() {
        when(attendanceService.flagForgottenCheckouts(vacancyApplicationId)).thenReturn(0);

        listener.on(event);

        verify(attendanceService).flagForgottenCheckouts(vacancyApplicationId);
    }

    @Test
    void on_aFailure_isRethrown_soThePublicationStaysIncomplete() {
        IllegalStateException failure = new IllegalStateException("database down");
        when(attendanceService.flagForgottenCheckouts(vacancyApplicationId)).thenThrow(failure);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(failure);
    }

    /**
     * The id is stored in {@code event_publication.listener_id}. It is frozen at the name Spring Modulith derived before
     * it was fixed (plan §18 BC-10), so the publications already waiting under it still reach this listener wherever
     * the class lives.
     */
    @Test
    void theListenerId_isFrozenAtItsOldDerivedName() throws NoSuchMethodException {
        Method on = VacancyAssignmentEndedListener.class.getDeclaredMethod("on", VacancyAssignmentEndedEvent.class);
        ApplicationModuleListener listening = on.getAnnotation(ApplicationModuleListener.class);

        assertThat(VacancyAssignmentEndedListener.ID).isEqualTo(
                "in.anytimework.atwbackend.attendance.application.VacancyAssignmentEndedListener.on("
                        + "in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent)");
        assertThat(listening).isNotNull();
        assertThat(listening.id()).isEqualTo(VacancyAssignmentEndedListener.ID);
    }
}
