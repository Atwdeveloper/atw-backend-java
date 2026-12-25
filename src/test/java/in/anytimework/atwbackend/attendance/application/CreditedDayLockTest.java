package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.application.CreditedDayLock.LockedEdit;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no database) for {@link CreditedDayLock}, the credited-day lock (payroll redesign
 * step 1h-3, plan §18 AJ-16, AP-1): the four refusals word for word, the settled-assignment refusal, the day lock's key,
 * and that every answer comes from payroll's lookup. Payroll and the attendance repository are mocks; the concurrency
 * itself needs PostgreSQL and is covered by the integration tests.
 */
class CreditedDayLockTest {

    /** Payroll's worker-lock salt ({@code PayrollCreditService.WORKER_LOCK_SALT}; private there, restated here). */
    private static final long PAYROLL_WORKER_LOCK_SALT = 0x5741474553L;
    /** Thursday 3 December 2026, a worked shift; Sunday 6 December 2026, a week-off. */
    private static final LocalDate THURSDAY = LocalDate.of(2026, 12, 3);
    private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 6);

    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final CreditedDayLock lock = new CreditedDayLock(payroll, attendances);

    private final UUID vacancyApplicationId = UUID.randomUUID();

    /** An assignment on a vacancy that ran from 2 to 30 Nov 2026; {@code payrollSettledAt} null = not settled. */
    private VacancyAssignmentSummary assignment(Instant payrollSettledAt) {
        return new VacancyAssignmentSummary(vacancyApplicationId, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), true, Instant.parse("2026-11-02T04:30:00Z"), VacancyType.DAILY, LocalTime.of(9, 0),
                LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY), new BigDecimal("800.00"), true, PayoutFrequency.DAILY,
                null, null, false, false, LocalDate.of(2026, 11, 30), null, null, LocalDate.of(2026, 11, 2), null, null,
                60, false, payrollSettledAt);
    }

    private void credited(LocalDate date) {
        when(payroll.hasCreditOn(vacancyApplicationId, date)).thenReturn(true);
    }

    // ---- the day lock ---------------------------------------------------------------------------------------------

    @Test
    void lockDays_takesTheAdvisoryLockUnderTheAssignmentsDayKey_andAsksPayrollNothing() {
        lock.lockDays(vacancyApplicationId);

        verify(attendances).lockAssignmentDays(CreditedDayLock.dayLockKey(vacancyApplicationId));
        verifyNoInteractions(payroll);
    }

    @Test
    void dayLockKey_isTheIdsHalvesXoredWithTheAttdaySalt() {
        UUID id = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");

        assertThat(CreditedDayLock.dayLockKey(id))
                .isEqualTo(id.getMostSignificantBits() ^ id.getLeastSignificantBits() ^ 0x415454444159L)
                .isEqualTo(CreditedDayLock.dayLockKey(UUID.fromString(id.toString())));
    }

    /**
     * Equal keys would deadlock a manual entry (day lock, then row) against the crediting routine (row, then payroll's
     * lock), so for the same id the day key must differ from payroll's assignment key ({@code PayrollCreditService
     * .lockKey}: the id's halves XOR-ed) and from its worker key ({@code workerLockKey}: that XOR-ed with the worker
     * salt). Both formulas are package-private in payroll, so they are restated here.
     */
    @Test
    void dayLockKey_neverEqualsPayrollsAssignmentOrWorkerKey_forTheSameId() {
        List<UUID> ids = List.of(UUID.fromString("00000000-0000-0000-0000-000000000000"),
                UUID.fromString("00000000-0000-0000-0000-000000000001"),
                UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff"),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

        for (UUID id : ids) {
            long payrollAssignmentKey = id.getMostSignificantBits() ^ id.getLeastSignificantBits();
            long payrollWorkerKey = payrollAssignmentKey ^ PAYROLL_WORKER_LOCK_SALT;
            assertThat(CreditedDayLock.dayLockKey(id)).as(id.toString())
                    .isNotEqualTo(payrollAssignmentKey)
                    .isNotEqualTo(payrollWorkerKey);
        }
    }

    // ---- the four refusals, word for word ---------------------------------------------------------------------------

    @Test
    void requireNotCredited_anEntryOnACreditedDay_isRefusedWithTheEntryMessage() {
        credited(THURSDAY);

        assertThatThrownBy(() -> lock.requireNotCredited(vacancyApplicationId, THURSDAY, LockedEdit.ENTRY))
                .isInstanceOfSatisfying(DayCreditedException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getCode()).isEqualTo("DAY_CREDITED").isEqualTo(DayCreditedException.DAY_CREDITED);
                })
                .hasMessage("The shift of 3 Dec 2026 is already credited to payroll, so its attendance is locked and "
                        + "can't be entered again. Overtime or week-off work still waiting for a decision can be approved "
                        + "(overtime with fewer minutes) or rejected; to change anything else, send a correction request "
                        + "for the day.");
    }

    @Test
    void requireNotCredited_anEntryOnAWeekOffPaidAsADayOff_isRefusedWithThePaidDayOffMessage() {
        credited(SUNDAY);

        assertThatThrownBy(() -> lock.requireNotCredited(vacancyApplicationId, SUNDAY, LockedEdit.ENTRY_PAID_DAY_OFF))
                .isInstanceOf(DayCreditedException.class)
                .hasMessage("The week-off of 6 Dec 2026 is already credited to payroll as a paid day off, so attendance "
                        + "can't be entered for it. To record work on it, send a correction request for the day.");
    }

    @Test
    void requireNotCredited_unitsOnACreditedDay_areRefusedWithTheUnitsMessage() {
        credited(THURSDAY);

        assertThatThrownBy(() -> lock.requireNotCredited(vacancyApplicationId, THURSDAY, LockedEdit.UNITS))
                .isInstanceOf(DayCreditedException.class)
                .hasMessage("The shift of 3 Dec 2026 is already credited to payroll with its approved units, so units "
                        + "can't be recorded again. To change the count, send a correction request for the day.");
    }

    @Test
    void requireNotCredited_aDecisionOnACreditedDay_isRefusedWithTheDecisionMessage() {
        credited(THURSDAY);

        assertThatThrownBy(() -> lock.requireNotCredited(vacancyApplicationId, THURSDAY, LockedEdit.DECISION))
                .isInstanceOf(DayCreditedException.class)
                .hasMessage("The shift of 3 Dec 2026 is already credited to payroll, so this request can't be decided "
                        + "any more: on a credited day only overtime, week-off work and correction requests can still be "
                        + "approved or rejected. To change anything else, send a correction request for the day.");
    }

    @Test
    void lockedEditMessages_writeTheDateAsEveryAttendanceMessageDoes() {
        assertThat(LockedEdit.ENTRY.message(LocalDate.of(2026, 12, 25))).startsWith("The shift of 25 Dec 2026 is ");
        assertThat(LockedEdit.ENTRY_PAID_DAY_OFF.message(LocalDate.of(2027, 1, 3)))
                .startsWith("The week-off of 3 Jan 2027 is ");
    }

    @Test
    void requireNotCredited_aDayWithNoCredit_passes_afterAskingPayrollForThatDay() {
        // Mockito's default answer: no credit on the day.
        assertThatCode(() -> lock.requireNotCredited(vacancyApplicationId, THURSDAY, LockedEdit.ENTRY))
                .doesNotThrowAnyException();

        verify(payroll).hasCreditOn(vacancyApplicationId, THURSDAY);
        verifyNoInteractions(attendances);
    }

    // ---- the read side ---------------------------------------------------------------------------------------------

    @Test
    void isCredited_isPayrollsAnswerForTheDay() {
        credited(THURSDAY);

        assertThat(lock.isCredited(vacancyApplicationId, THURSDAY)).isTrue();
        assertThat(lock.isCredited(vacancyApplicationId, THURSDAY.plusDays(1))).isFalse();
    }

    @Test
    void creditedDates_isPayrollsAnswer_inOneCall() {
        UUID other = UUID.randomUUID();
        List<UUID> ids = List.of(vacancyApplicationId, other);
        Map<UUID, Set<LocalDate>> answer = Map.of(vacancyApplicationId, Set.of(THURSDAY, SUNDAY));
        when(payroll.creditedDates(ids, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))).thenReturn(answer);

        assertThat(lock.creditedDates(ids, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31))).isEqualTo(answer);
    }

    // ---- settled assignments (plan §18 AP-1) -----------------------------------------------------------------------

    @Test
    void requireNotSettled_aSettledAssignment_isRefused_withTheSettledMessage() {
        VacancyAssignmentSummary settled = assignment(Instant.parse("2026-12-02T20:30:00Z"));

        assertThatThrownBy(() -> lock.requireNotSettled(settled))
                .isInstanceOfSatisfying(BusinessRuleException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT))
                .hasMessage("This assignment's pay is settled, so attendance can't be entered or changed here any more. "
                        + "A day already credited to payroll can still be corrected with a correction request.");
        verifyNoInteractions(payroll, attendances);
    }

    @Test
    void requireNotSettled_anAssignmentNotSettled_passes() {
        assertThatCode(() -> lock.requireNotSettled(assignment(null))).doesNotThrowAnyException();
        verifyNoInteractions(payroll, attendances);
    }
}
