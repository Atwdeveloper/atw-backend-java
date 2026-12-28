package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsServiceImpl.LateNoticeRunResult;
import in.anytimework.atwbackend.payroll.credit.domain.LateNoticeArrearsStatus;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryLateNoticeSavedEvent;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Propagation;

import java.lang.reflect.Method;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link LateNoticeArrearsListener} (payroll redesign step 2a-3, plan §18 AS-22, AT-5): it hands
 * each saved late notice to a pass, never swallows a failure of the pass (a swallowed one would mark the publication
 * completed and lose the retry), and its stored listener id and its "no surrounding transaction" setting are pinned.
 * The service is a mock; the asynchronous delivery after the save commits is Spring Modulith's and needs the
 * integration tests. Shaped like {@code AttendanceDayFinalizedListenerTest}.
 */
class LateNoticeArrearsListenerTest {

    private final LateNoticeArrearsServiceImpl service = mock(LateNoticeArrearsServiceImpl.class);
    private final LateNoticeArrearsListener listener = new LateNoticeArrearsListener(service);
    private final UUID notice = UUID.randomUUID();
    private final StatutoryLateNoticeSavedEvent event = new StatutoryLateNoticeSavedEvent(notice);

    @Test
    void on_handsTheNoticeToAPass() {
        when(service.runPass(notice)).thenReturn(new LateNoticeRunResult(LateNoticeArrearsStatus.PENDING, 3, 4, 1, 0));

        listener.on(event);

        verify(service).runPass(notice);
    }

    /** A business failure is logged at WARN and rethrown as it is. */
    @Test
    void on_aBusinessFailure_isRethrownAsItIs() {
        BusinessRuleException refusal = new BusinessRuleException("The statutory version can't be read.");
        when(service.runPass(notice)).thenThrow(refusal);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(refusal);
    }

    /** Anything else is logged at ERROR and rethrown as it is: the publication stays incomplete for a retry. */
    @Test
    void on_anUnexpectedFailure_isRethrownAsItIs() {
        IllegalStateException failure = new IllegalStateException("connection reset");
        when(service.runPass(notice)).thenThrow(failure);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(failure);
    }

    /**
     * The id is stored in {@code event_publication.listener_id} (renaming it orphans the outstanding publications),
     * and the listener runs with no surrounding transaction: the pass's own transactions must each commit alone (plan
     * §18 AT-15). Other tests await this id.
     */
    @Test
    void theListenerId_andItsMissingTransaction_arePinned() throws NoSuchMethodException {
        Method on = LateNoticeArrearsListener.class.getDeclaredMethod("on", StatutoryLateNoticeSavedEvent.class);
        ApplicationModuleListener listening = on.getAnnotation(ApplicationModuleListener.class);

        assertThat(LateNoticeArrearsListener.ID).isEqualTo("payroll.late-notice-arrears");
        assertThat(listening).isNotNull();
        assertThat(listening.id()).isEqualTo(LateNoticeArrearsListener.ID);
        assertThat(listening.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
    }
}
