package in.anytimework.atwbackend.attendance.application;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.AttendanceSetting;
import in.anytimework.atwbackend.attendance.domain.AttendanceSettingRepository;
import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link AttendanceSettingService}. The clock's "today" is 1 December
 * 2026, so every change takes effect on 2 December ({@link #tomorrow}).
 */
class AttendanceSettingServiceTest {

    private final AttendanceSettingRepository settings = mock(AttendanceSettingRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);

    private final UUID companyId = UUID.randomUUID();
    private final LocalDate tomorrow = LocalDate.of(2026, 12, 2);

    private AttendanceSettingService service() {
        return new AttendanceSettingService(settings, companyLookup, payrollSettingLookup, clock);
    }

    private void stubDefaultGrace(int minutes) {
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.GRACE_PERIOD_DEFAULT_MINUTES), any()))
                .thenReturn(BigDecimal.valueOf(minutes));
    }

    private void stubAllowedRange(int min, int max) {
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.GRACE_PERIOD_MIN_MINUTES), any())).thenReturn(BigDecimal.valueOf(min));
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.GRACE_PERIOD_MAX_MINUTES), any())).thenReturn(BigDecimal.valueOf(max));
    }

    @Test
    void getEffective_noCompanyRowExists_fallsBackToPlatformDefault() {
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(eq(companyId), any()))
                .thenReturn(Optional.empty());
        stubDefaultGrace(30);

        AttendanceSettingView view = service().getEffective(companyId, LocalDate.of(2026, 12, 1));

        assertThat(view.companyOverride()).isFalse();
        assertThat(view.graceMinutes()).isEqualTo(30);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        // Overtime waits for approval unless a company chose Auto (plan §18 AJ-11, DEFAULT_OVERTIME_MODE).
        assertThat(view.overtimeApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.weekOffWorkApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        // Normal days are credited at check-out unless a company chose Manual (plan §18 AJ-12).
        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(view.effectiveFrom()).isNull();
    }

    @Test
    void getEffective_companyRowExists_returnsItsOwnValues() {
        AttendanceSetting row = new AttendanceSetting(companyId, 45, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.MANUAL, LocalDate.of(2026, 11, 15));
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(eq(companyId), any()))
                .thenReturn(Optional.of(row));

        AttendanceSettingView view = service().getEffective(companyId, LocalDate.of(2026, 12, 1));

        assertThat(view.companyOverride()).isTrue();
        assertThat(view.graceMinutes()).isEqualTo(45);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.overtimeApprovalMode()).isEqualTo(ApprovalMode.AUTO); // the company's choice, not the default
        assertThat(view.weekOffWorkApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.effectiveFrom()).isEqualTo(LocalDate.of(2026, 11, 15));
    }

    @Test
    void update_unknownCompany_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(false);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(30, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Unknown company");
        verify(settings, never()).save(any());
    }

    @Test
    void update_graceMinutesBelowAllowedRange_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(10, 60);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(5, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("graceMinutes");
        verify(settings, never()).save(any());
    }

    @Test
    void update_graceMinutesAboveAllowedRange_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(90, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("graceMinutes");
    }

    @Test
    void update_noPendingRowYet_createsNewRowEffectiveTomorrow() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(45, ApprovalMode.MANUAL, ApprovalMode.AUTO,
                ApprovalMode.AUTO, ApprovalMode.MANUAL);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.effectiveFrom()).isEqualTo(tomorrow);
        assertThat(view.graceMinutes()).isEqualTo(45);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.companyOverride()).isTrue();
    }

    @Test
    void update_alreadyHasPendingRowForTomorrow_editsInPlace_doesNotInsertSecondRow() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        AttendanceSetting pending = new AttendanceSetting(companyId, 20, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, tomorrow);
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.of(pending));
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(50, ApprovalMode.MANUAL, ApprovalMode.MANUAL,
                ApprovalMode.MANUAL, ApprovalMode.MANUAL);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.graceMinutes()).isEqualTo(50);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        // All five values are applied to the same row.
        assertThat(pending.getOvertimeApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(pending.getWeekOffWorkApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(pending.getNormalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        verify(settings).save(pending); // the SAME row instance, edited in place - never a second insert
    }

    @Test
    void update_normalDayModeGiven_replacesTheModeInForce() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        AttendanceSetting inForce = new AttendanceSetting(companyId, 20, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.MANUAL, LocalDate.of(2026, 11, 15));
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(eq(companyId), any()))
                .thenReturn(Optional.of(inForce));
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(20, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, ApprovalMode.AUTO);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(view.effectiveFrom()).isEqualTo(tomorrow);
    }

    @Test
    void update_normalDayModeLeftOut_keepsTheModeInForceOnTheEffectiveDate() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        // The company's own row from 15 Nov chose Manual normal days, and it is still the row in force tomorrow.
        AttendanceSetting inForce = new AttendanceSetting(companyId, 20, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.MANUAL, LocalDate.of(2026, 11, 15));
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(companyId, tomorrow))
                .thenReturn(Optional.of(inForce));
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(30, ApprovalMode.AUTO, ApprovalMode.MANUAL,
                ApprovalMode.AUTO, null);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.graceMinutes()).isEqualTo(30);
        assertThat(view.effectiveFrom()).isEqualTo(tomorrow);
        assertThat(inForce.getGraceMinutes()).isEqualTo(20); // the row in force is left alone: a new row is scheduled
    }

    @Test
    void update_normalDayModeLeftOut_companyNeverChoseOne_staysAuto() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        stubDefaultGrace(15);
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(eq(companyId), any()))
                .thenReturn(Optional.empty());
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(30, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, null);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.AUTO);
    }

    @Test
    void update_normalDayModeLeftOut_secondSaveOnTheSameDay_keepsWhatTheFirstChose() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        // Earlier today the company scheduled Manual normal days for tomorrow, so that row is the one in force then.
        AttendanceSetting pending = new AttendanceSetting(companyId, 20, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.MANUAL, tomorrow);
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(companyId, tomorrow))
                .thenReturn(Optional.of(pending));
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, tomorrow)).thenReturn(Optional.of(pending));
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(40, ApprovalMode.AUTO, ApprovalMode.AUTO,
                ApprovalMode.AUTO, null);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.graceMinutes()).isEqualTo(40);
        assertThat(view.normalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(pending.getNormalDayApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        verify(settings).save(pending);
    }
}
