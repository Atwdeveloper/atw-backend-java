package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollCreditIngestionService;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no database) for the credited flag of {@link AttendanceReportService}'s two
 * reports (payroll redesign step 1h-3, plan §18 AP-6): each row says whether payroll has already credited its day, read
 * with ONE {@link CreditedDayLock#creditedDates} call per page or month - the rows' assignments, from the earliest to
 * the latest row's date - and none at all when there are no rows; never one question per row. The credited-day lock
 * is a REAL {@link CreditedDayLock} over a mocked payroll lookup ({@link #payroll}); the repositories and lookups are
 * mocks (unstubbed, they answer "nothing": no decisions, no workers, which these tests don't look at).
 */
@SuppressWarnings("unchecked")
class AttendanceReportServiceTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** Monday 30 November 2026, the daily report's date. */
    private static final LocalDate DAY = LocalDate.of(2026, 11, 30);

    private final AttendanceRepository attendances = mock(AttendanceRepository.class);
    private final AttendanceApprovalRepository approvalRepository = mock(AttendanceApprovalRepository.class);
    private final PayrollCreditIngestionService payroll = mock(PayrollCreditIngestionService.class);
    private final VacancyAssignmentLookupService vacancyApplicationLookup = mock(VacancyAssignmentLookupService.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);

    private final AttendanceReportService service = new AttendanceReportService(attendances,
            new AttendanceApprovals(approvalRepository, adminActorLookup), new CreditedDayLock(payroll, attendances),
            vacancyApplicationLookup, workerLookup, adminActorLookup,
            Clock.fixed(Instant.parse("2026-12-01T06:30:00Z"), IST));

    private final UUID workerId = UUID.randomUUID();

    /** A day {@code vacancyApplicationId}'s worker was entered for by hand, 09:00-18:00 IST on {@code date}. */
    private static Attendance row(UUID vacancyApplicationId, LocalDate date) {
        Attendance row = new Attendance(vacancyApplicationId, date, date.atTime(9, 0).atZone(IST).toInstant(),
                date.atTime(18, 0).atZone(IST).toInstant(), null, UUID.randomUUID(), false);
        ReflectionTestUtils.setField(row, "id", UUID.randomUUID());
        return row;
    }

    /** The daily report's query answers {@code rows} as one page. */
    private void dailyRows(List<Attendance> rows) {
        Pageable pageable = PageRequest.of(0, 20);
        Page<Attendance> page = new PageImpl<>(rows, pageable, rows.size());
        when(attendances.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);
    }

    private static AttendanceSearchCriteria onDay(LocalDate date) {
        return new AttendanceSearchCriteria(date, null, null, null, null);
    }

    // ---- the daily report -------------------------------------------------------------------------------------------

    @Test
    void dailyReport_marksEachRowCredited_fromOneCreditedDatesCallForThePage() {
        UUID creditedAssignment = UUID.randomUUID();
        UUID openAssignment = UUID.randomUUID();
        UUID otherDayAssignment = UUID.randomUUID();
        dailyRows(List.of(row(creditedAssignment, DAY), row(openAssignment, DAY), row(otherDayAssignment, DAY)));
        // Payroll answers per assignment; a credit on another date of the same assignment doesn't mark this one.
        when(payroll.creditedDates(List.of(creditedAssignment, openAssignment, otherDayAssignment), DAY, DAY))
                .thenReturn(Map.of(creditedAssignment, Set.of(DAY), otherDayAssignment, Set.of(DAY.minusDays(1))));

        PageResponse<AttendanceView> page = service.dailyReport(onDay(DAY), PageRequest.of(0, 20));

        assertThat(page.content()).extracting(AttendanceView::vacancyApplicationId, AttendanceView::credited)
                .containsExactly(tuple(creditedAssignment, true), tuple(openAssignment, false),
                        tuple(otherDayAssignment, false));
        // One question for the whole page, never one per row.
        verify(payroll).creditedDates(List.of(creditedAssignment, openAssignment, otherDayAssignment), DAY, DAY);
        verifyNoMoreInteractions(payroll);
    }

    @Test
    void dailyReport_anEmptyPage_asksPayrollNothing() {
        dailyRows(List.of());

        PageResponse<AttendanceView> page = service.dailyReport(onDay(DAY), PageRequest.of(0, 20));

        assertThat(page.content()).isEmpty();
        verifyNoInteractions(payroll);
    }

    // ---- the monthly register ---------------------------------------------------------------------------------------

    @Test
    void monthlyRegister_readsTheCreditedDays_ofEachAssignment_fromTheEarliestToTheLatestRow_inOneCall() {
        // A worker who held two assignments in November 2026; the rows come oldest first, as the query sorts them.
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        LocalDate nov3 = LocalDate.of(2026, 11, 3);
        LocalDate nov4 = LocalDate.of(2026, 11, 4);
        LocalDate nov20 = LocalDate.of(2026, 11, 20);
        LocalDate nov27 = LocalDate.of(2026, 11, 27);
        when(vacancyApplicationLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(first, second));
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(first, second), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of(row(first, nov3), row(first, nov4), row(second, nov20), row(second, nov27)));
        when(payroll.creditedDates(List.of(first, second), nov3, nov27))
                .thenReturn(Map.of(first, Set.of(nov3, nov4), second, Set.of(nov20)));

        List<AttendanceView> register = service.monthlyRegister(null, workerId, YearMonth.of(2026, 11));

        assertThat(register).extracting(AttendanceView::vacancyApplicationId, AttendanceView::attendanceDate,
                        AttendanceView::credited)
                .containsExactly(tuple(first, nov3, true), tuple(first, nov4, true), tuple(second, nov20, true),
                        tuple(second, nov27, false));
        // Each assignment once, from the earliest row (not the 1st) to the latest (not the 30th).
        verify(payroll).creditedDates(List.of(first, second), nov3, nov27);
        verifyNoMoreInteractions(payroll);
    }

    @Test
    void monthlyRegister_noRows_asksPayrollNothing() {
        UUID vacancyApplicationId = UUID.randomUUID();
        when(vacancyApplicationLookup.exists(vacancyApplicationId)).thenReturn(true);
        when(attendances.findByVacancyApplicationIdInAndAttendanceDateBetweenOrderByAttendanceDateAsc(
                List.of(vacancyApplicationId), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)))
                .thenReturn(List.of());

        List<AttendanceView> register = service.monthlyRegister(vacancyApplicationId, null, YearMonth.of(2026, 11));

        assertThat(register).isEmpty();
        verifyNoInteractions(payroll);
    }
}
