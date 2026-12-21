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

/** Pure unit tests (no Spring context, no DB) for {@link AttendanceSettingService}. */
class AttendanceSettingServiceTest {

    private final AttendanceSettingRepository settings = mock(AttendanceSettingRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T06:00:00Z"), ZoneOffset.UTC);

    private final UUID companyId = UUID.randomUUID();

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
        assertThat(view.overtimeApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(view.weekOffWorkApprovalMode()).isEqualTo(ApprovalMode.AUTO);
        assertThat(view.effectiveFrom()).isNull();
    }

    @Test
    void getEffective_companyRowExists_returnsItsOwnValues() {
        AttendanceSetting row = new AttendanceSetting(companyId, 45, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, LocalDate.of(2026, 11, 15));
        when(settings.findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(eq(companyId), any()))
                .thenReturn(Optional.of(row));

        AttendanceSettingView view = service().getEffective(companyId, LocalDate.of(2026, 12, 1));

        assertThat(view.companyOverride()).isTrue();
        assertThat(view.graceMinutes()).isEqualTo(45);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        assertThat(view.effectiveFrom()).isEqualTo(LocalDate.of(2026, 11, 15));
    }

    @Test
    void update_unknownCompany_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(false);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(30, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Unknown company");
        verify(settings, never()).save(any());
    }

    @Test
    void update_graceMinutesBelowAllowedRange_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(10, 60);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(5, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("graceMinutes");
        verify(settings, never()).save(any());
    }

    @Test
    void update_graceMinutesAboveAllowedRange_throwsValidationException() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(90, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO);

        assertThatThrownBy(() -> service().update(companyId, command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("graceMinutes");
    }

    @Test
    void update_noPendingRowYet_createsNewRowEffectiveTomorrow() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, LocalDate.of(2026, 12, 2))).thenReturn(Optional.empty());
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(45, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.effectiveFrom()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(view.graceMinutes()).isEqualTo(45);
        assertThat(view.companyOverride()).isTrue();
    }

    @Test
    void update_alreadyHasPendingRowForTomorrow_editsInPlace_doesNotInsertSecondRow() {
        when(companyLookup.exists(companyId)).thenReturn(true);
        stubAllowedRange(0, 60);
        AttendanceSetting pending = new AttendanceSetting(companyId, 20, ApprovalMode.AUTO, ApprovalMode.AUTO, ApprovalMode.AUTO, LocalDate.of(2026, 12, 2));
        when(settings.findByCompanyIdAndEffectiveFrom(companyId, LocalDate.of(2026, 12, 2))).thenReturn(Optional.of(pending));
        when(settings.save(any())).thenAnswer(inv -> inv.getArgument(0));
        UpdateAttendanceSettingCommand command = new UpdateAttendanceSettingCommand(50, ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.MANUAL);

        AttendanceSettingView view = service().update(companyId, command);

        assertThat(view.graceMinutes()).isEqualTo(50);
        assertThat(view.lateArrivalApprovalMode()).isEqualTo(ApprovalMode.MANUAL);
        verify(settings).save(pending); // the SAME row instance, edited in place - never a second insert
    }
}
