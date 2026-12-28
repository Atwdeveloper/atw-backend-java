package in.anytimework.atwbackend.attendance.application;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.transaction.annotation.Propagation;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link ReleasePayAtExitListener} (payroll redesign step 1i, plan §18 AJ-21): the ending of a
 * Salary assignment releases all of its Pending pay at exit (no end date), the ending of any other type does nothing,
 * a failure is logged (WARN for a business failure, ERROR for anything else) and rethrown as it is so the publication
 * stays incomplete for the outbox job, and the stored listener id and its "no surrounding transaction" setting are
 * pinned. The lookup and payroll are mocks; the delivery after the ending commits is covered by
 * {@code attendance.ExitReleaseIntegrationTest}.
 */
class ReleasePayAtExitListenerTest {

    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final ReleasePayAtExitListener listener = new ReleasePayAtExitListener(assignmentLookup, payroll);

    private final UUID vacancyApplicationId = UUID.randomUUID();
    private final VacancyAssignmentEndedEvent event = new VacancyAssignmentEndedEvent(vacancyApplicationId,
            AssignmentEndedReason.COMPANY_REMOVAL, Instant.parse("2026-12-01T08:30:00Z"));

    private final Logger logger = (Logger) LoggerFactory.getLogger(ReleasePayAtExitListener.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stopCapturingLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void theEndingOfASalaryAssignment_releasesAllOfItsPendingPay_withNoEndDate() {
        endedAssignment(VacancyType.SALARY);
        when(payroll.releaseAtExit(vacancyApplicationId, null)).thenReturn(3);

        listener.on(event);

        verify(payroll).releaseAtExit(vacancyApplicationId, null);
        verifyNoMoreInteractions(payroll);
        assertThat(logs.list).as("nothing to warn about").isEmpty();
    }

    /** Payroll's call is safe to repeat: an exit already recorded releases nothing and is no failure. */
    @Test
    void aRepeatedEnding_thatReleasesNothing_isDoneQuietly() {
        endedAssignment(VacancyType.SALARY);
        when(payroll.releaseAtExit(vacancyApplicationId, null)).thenReturn(0);

        listener.on(event);

        verify(payroll).releaseAtExit(vacancyApplicationId, null);
        assertThat(logs.list).isEmpty();
    }

    /** Daily, Hourly and Piece Rate pay is already Released when it is credited: their endings ask payroll nothing. */
    @ParameterizedTest
    @EnumSource(value = VacancyType.class, names = "SALARY", mode = EnumSource.Mode.EXCLUDE)
    void theEndingOfAnyOtherType_releasesNothing(VacancyType type) {
        endedAssignment(type);

        listener.on(event);

        verifyNoInteractions(payroll);
        assertThat(logs.list).isEmpty();
    }

    /** A business failure (the assignment can't be found, say) is logged at WARN and rethrown as it is. */
    @Test
    void aBusinessFailure_isLoggedAtWarn_andRethrownAsItIs() {
        endedAssignment(VacancyType.SALARY);
        BusinessRuleException refusal = new BusinessRuleException("Payroll refused the release.");
        when(payroll.releaseAtExit(vacancyApplicationId, null)).thenThrow(refusal);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(refusal);

        assertThat(logs.list).extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
                .containsExactly(tuple(Level.WARN, "Couldn't release the pay of assignment " + vacancyApplicationId
                        + " at its exit: Payroll refused the release."));
    }

    /** Anything else is logged at ERROR with its stack trace and rethrown: the publication stays incomplete. */
    @Test
    void anUnexpectedFailure_isLoggedAtError_andRethrownAsItIs() {
        endedAssignment(VacancyType.SALARY);
        IllegalStateException failure = new IllegalStateException("connection reset");
        when(payroll.releaseAtExit(vacancyApplicationId, null)).thenThrow(failure);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(failure);

        assertThat(logs.list).hasSize(1);
        ILoggingEvent logged = logs.list.get(0);
        assertThat(logged.getLevel()).isEqualTo(Level.ERROR);
        assertThat(logged.getFormattedMessage()).isEqualTo("Couldn't release the pay of assignment "
                + vacancyApplicationId + " at its exit; the publication stays incomplete");
        assertThat(logged.getThrowableProxy()).isNotNull();
        assertThat(logged.getThrowableProxy().getMessage()).isEqualTo("connection reset");
    }

    /** A failing lookup goes the same way: nothing is released, the failure is rethrown for a retry. */
    @Test
    void aFailingLookup_releasesNothing_andIsRethrown() {
        IllegalStateException failure = new IllegalStateException("database down");
        when(assignmentLookup.get(vacancyApplicationId)).thenThrow(failure);

        assertThatThrownBy(() -> listener.on(event)).isSameAs(failure);

        verifyNoInteractions(payroll);
        assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.ERROR);
    }

    /**
     * The id is stored in {@code event_publication.listener_id} (renaming it orphans the outstanding publications),
     * and the listener runs with no surrounding transaction: payroll's release must run in a READ COMMITTED
     * transaction of its own.
     */
    @Test
    void theListenerId_andItsMissingTransaction_arePinned() throws NoSuchMethodException {
        Method on = ReleasePayAtExitListener.class.getDeclaredMethod("on", VacancyAssignmentEndedEvent.class);
        ApplicationModuleListener listening = on.getAnnotation(ApplicationModuleListener.class);

        assertThat(ReleasePayAtExitListener.ID).isEqualTo("attendance.release-pay-at-exit");
        assertThat(listening).isNotNull();
        assertThat(listening.id()).isEqualTo(ReleasePayAtExitListener.ID);
        assertThat(listening.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
    }

    /** The lookup answers an assignment of {@code type} that ended on 1 Dec 2026 (a vacancy running 2 Nov to 31 Dec). */
    private void endedAssignment(VacancyType type) {
        VacancyAssignmentSummary assignment = new VacancyAssignmentSummary(vacancyApplicationId, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), false, Instant.parse("2026-11-02T04:30:00Z"), type,
                LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true,
                PayoutFrequency.DAILY, null, null, false, false, LocalDate.of(2026, 12, 31), null, null,
                LocalDate.of(2026, 11, 2), Instant.parse("2026-12-01T08:30:00Z"), AssignmentEndedReason.COMPANY_REMOVAL,
                60, false, null);
        when(assignmentLookup.get(vacancyApplicationId)).thenReturn(assignment);
    }
}
