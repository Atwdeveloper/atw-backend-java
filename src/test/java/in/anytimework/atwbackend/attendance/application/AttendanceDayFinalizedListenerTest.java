package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Propagation;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Pure unit tests for {@link AttendanceDayFinalizedListener} (payroll redesign step 1h-3, plan §18 AP-4): it hands
 * each event to the creditor, never swallows a failure (a swallowed one would mark the publication completed and lose
 * the retry), and its stored listener id and its "no surrounding transaction" setting are pinned. The creditor is a
 * mock; the asynchronous delivery after the commit is Spring Modulith's and needs the integration tests.
 */
class AttendanceDayFinalizedListenerTest {

    private final AttendanceDayCreditor creditor = mock(AttendanceDayCreditor.class);
    private final AttendanceDayFinalizedListener listener = new AttendanceDayFinalizedListener(creditor);
    private final AttendanceDayFinalizedEvent event = new AttendanceDayFinalizedEvent(UUID.randomUUID(),
            UUID.randomUUID(), UUID.randomUUID(), LocalDate.of(2026, 12, 1));

    @Test
    void on_handsTheEventToTheCreditor() {
        listener.on(event);

        verify(creditor).creditFromEvent(event);
    }

    /** A business failure (e.g. a Payroll Setting not set for the day) is logged at WARN and rethrown as it is. */
    @Test
    void on_aBusinessFailure_isRethrownAsItIs() {
        BusinessRuleException refusal = new BusinessRuleException("No Payroll Setting is set for 1 Dec 2026.");
        doThrow(refusal).when(creditor).creditFromEvent(event);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(refusal);
    }

    /** Anything else is logged at ERROR and rethrown as it is: the publication stays incomplete for a retry. */
    @Test
    void on_anUnexpectedFailure_isRethrownAsItIs() {
        IllegalStateException failure = new IllegalStateException("connection reset");
        doThrow(failure).when(creditor).creditFromEvent(event);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(failure);
    }

    /**
     * The id is stored in {@code event_publication.listener_id} (renaming it orphans the outstanding publications),
     * and the listener runs with no surrounding transaction: the routine's own transactions must each commit alone.
     */
    @Test
    void theListenerId_andItsMissingTransaction_arePinned() throws NoSuchMethodException {
        Method on = AttendanceDayFinalizedListener.class.getDeclaredMethod("on", AttendanceDayFinalizedEvent.class);
        ApplicationModuleListener listening = on.getAnnotation(ApplicationModuleListener.class);

        assertThat(AttendanceDayFinalizedListener.ID).isEqualTo("attendance.credit-final-day");
        assertThat(listening).isNotNull();
        assertThat(listening.id()).isEqualTo(AttendanceDayFinalizedListener.ID);
        assertThat(listening.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
    }
}
