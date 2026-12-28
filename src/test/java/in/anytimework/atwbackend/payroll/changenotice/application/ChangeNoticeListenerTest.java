package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Propagation;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link ChangeNoticeListener} (payroll redesign step 2d): each event goes to the right notice (a
 * minimum wage event by its kind), a failure is never swallowed (a swallowed one would mark the publication completed
 * and lose the retry), and the three stored listener ids and their "no surrounding transaction" setting are pinned.
 * The service is a mock; the delivery after the commit is Spring Modulith's and needs the integration tests. Shaped
 * like {@code LateNoticeArrearsListenerTest}.
 */
class ChangeNoticeListenerTest {

    private final ChangeNoticeService service = mock(ChangeNoticeService.class);
    private final ChangeNoticeListener listener = new ChangeNoticeListener(service);
    private final UUID source = UUID.randomUUID();

    @Test
    void aSavedChange_getsItsChangeNotice() {
        when(service.notifyChange(ChangeSourceKind.STATUTORY_VERSION, source)).thenReturn("Queued 2 emails.");

        listener.onSaved(new PayrollChangeSavedEvent(ChangeSourceKind.STATUTORY_VERSION, source));

        verify(service).notifyChange(ChangeSourceKind.STATUTORY_VERSION, source);
        verifyNoMoreInteractions(service);
    }

    @Test
    void aWithdrawnChange_getsItsWithdrawal() {
        when(service.notifyWithdrawn(ChangeSourceKind.PAYROLL_SETTING, source)).thenReturn("No company had been told.");

        listener.onWithdrawn(new PayrollChangeWithdrawnEvent(ChangeSourceKind.PAYROLL_SETTING, source));

        verify(service).notifyWithdrawn(ChangeSourceKind.PAYROLL_SETTING, source);
        verifyNoMoreInteractions(service);
    }

    @Test
    void aMinimumWageEvent_goesByItsKind() {
        listener.onMinimumWageRateChanged(
                new MinimumWageRateChangedEvent(source, MinimumWageRateChangedEvent.Kind.SAVED));
        verify(service).notifyChange(ChangeSourceKind.MINIMUM_WAGE_RATE, source);

        listener.onMinimumWageRateChanged(
                new MinimumWageRateChangedEvent(source, MinimumWageRateChangedEvent.Kind.WITHDRAWN));
        verify(service).notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, source);
        verifyNoMoreInteractions(service);
    }

    /** A business failure is logged at WARN and rethrown as it is. */
    @Test
    void aBusinessFailure_isRethrownAsItIs() {
        BusinessRuleException refusal = new BusinessRuleException("The change can't be read.");
        when(service.notifyChange(ChangeSourceKind.STATUTORY_VERSION, source)).thenThrow(refusal);

        assertThatThrownBy(() -> listener.onSaved(new PayrollChangeSavedEvent(ChangeSourceKind.STATUTORY_VERSION,
                source))).isSameAs(refusal);
    }

    /** Anything else is logged at ERROR and rethrown as it is: the publication stays incomplete for a retry. */
    @Test
    void anUnexpectedFailure_isRethrownAsItIs() {
        IllegalStateException failure = new IllegalStateException("connection reset");
        when(service.notifyWithdrawn(ChangeSourceKind.MINIMUM_WAGE_RATE, source)).thenThrow(failure);

        assertThatThrownBy(() -> listener.onMinimumWageRateChanged(new MinimumWageRateChangedEvent(source,
                MinimumWageRateChangedEvent.Kind.WITHDRAWN))).isSameAs(failure);
    }

    /**
     * The ids are stored in {@code event_publication.listener_id} (renaming one orphans the outstanding publications),
     * and the listeners run with no surrounding transaction: each company's transaction must commit alone.
     */
    @Test
    void theListenerIds_andTheirMissingTransaction_arePinned() throws NoSuchMethodException {
        assertThat(ChangeNoticeListener.SAVED_ID).isEqualTo("payroll.change-notice.saved");
        assertThat(ChangeNoticeListener.WITHDRAWN_ID).isEqualTo("payroll.change-notice.withdrawn");
        assertThat(ChangeNoticeListener.MINIMUM_WAGE_ID).isEqualTo("payroll.change-notice.minimum-wage");
        assertThat(Set.of(ChangeNoticeListener.SAVED_ID, ChangeNoticeListener.WITHDRAWN_ID,
                ChangeNoticeListener.MINIMUM_WAGE_ID)).hasSize(3);

        assertListening("onSaved", PayrollChangeSavedEvent.class, ChangeNoticeListener.SAVED_ID);
        assertListening("onWithdrawn", PayrollChangeWithdrawnEvent.class, ChangeNoticeListener.WITHDRAWN_ID);
        assertListening("onMinimumWageRateChanged", MinimumWageRateChangedEvent.class,
                ChangeNoticeListener.MINIMUM_WAGE_ID);
    }

    private static void assertListening(String method, Class<?> eventType, String id) throws NoSuchMethodException {
        Method on = ChangeNoticeListener.class.getDeclaredMethod(method, eventType);
        ApplicationModuleListener listening = on.getAnnotation(ApplicationModuleListener.class);
        assertThat(listening).as(method).isNotNull();
        assertThat(listening.id()).as(method).isEqualTo(id);
        assertThat(listening.propagation()).as(method).isEqualTo(Propagation.NOT_SUPPORTED);
    }
}
