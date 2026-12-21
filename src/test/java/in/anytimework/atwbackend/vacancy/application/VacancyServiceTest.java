package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateSummary;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutoryLookup;
import in.anytimework.atwbackend.payroll.application.lookup.DesignationStatutorySwitches;
import in.anytimework.atwbackend.payroll.application.lookup.PayComponentLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.LegacyStatutoryRate;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateLookupService;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollRateNotConfiguredException;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndingService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentLookupService;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentSummary;
import in.anytimework.atwbackend.vacancy.domain.AssignmentEndedReason;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplication;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyApplicationStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests (no Spring context, no DB) for {@link VacancyService}'s business rules - mirrors
 * {@code CompanyServiceStatusGuardTest}'s style and organization exactly. Covers {@link VacancyService#create}'s
 * cross-module validation, the full field-locking tier enforcement and directional constraints that
 * {@link VacancyService#update} is responsible for (the most important behavior in this module - see
 * {@link Vacancy}'s class Javadoc), {@link VacancyService#publish}'s complete fail-closed validation
 * chain plus its cost-snapshot stamping, and {@link VacancyService#costPreview}'s live breakdown.
 */
class VacancyServiceTest {

    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final VacancyStatusHistoryRepository statusHistory = mock(VacancyStatusHistoryRepository.class);
    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final DesignationLookupService designationLookup = mock(DesignationLookupService.class);
    private final MinimumWageRateLookupService minimumWageRateLookup = mock(MinimumWageRateLookupService.class);
    private final PayrollRateLookupService payrollRateLookup = mock(PayrollRateLookupService.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final DesignationStatutoryLookup designationStatutoryLookup = mock(DesignationStatutoryLookup.class);
    private final PayComponentLookupService payComponentLookup = mock(PayComponentLookupService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEndingService = mock(VacancyAssignmentEndingService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID companyId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID stateId = UUID.randomUUID();
    private final UUID skillCategoryId = UUID.randomUUID();

    private VacancyService service() {
        return new VacancyService(vacancies, statusHistory, applications, companyLookup, designationLookup,
                minimumWageRateLookup, payrollSettingLookup, payrollRateLookup, designationStatutoryLookup, payComponentLookup,
                adminActorLookup,
                assignmentLookup,
                assignmentEndingService, currentAdmin, clock);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    /** A DRAFT vacancy: DAILY, payRate 600.00 (above the 500.00 floor used by stubMinimumWagePasses()), bonus exactly at the 8.33% floor, a plain day shift. */
    private Vacancy draftVacancy() {
        return new Vacancy("VAC0000001", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, null, null, false, true, null, null);
    }

    private Vacancy salaryVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000002", companyId, companyAddressId, designationId, VacancyType.SALARY,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.MONTHLY, null, null,
                false, null, null, false, true, null, null);
    }

    private Vacancy hourlyVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000007", companyId, companyAddressId, designationId, VacancyType.HOURLY,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, null, null,
                false, null, null, false, true, null, null);
    }

    private Vacancy pieceRateVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000008", companyId, companyAddressId, designationId, VacancyType.PIECE_RATE,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, null, null,
                false, null, null, false, true, null, null);
    }

    private Vacancy nightShiftVacancy(boolean transportSafetyConfirmed) {
        return new Vacancy("VAC0000003", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(22, 0), LocalTime.of(6, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                transportSafetyConfirmed, null, null, false, true, null, null);
    }

    private Vacancy lowBonusVacancy() {
        return new Vacancy("VAC0000004", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("5.00"), null,
                false, null, null, false, true, null, null);
    }

    /** Like {@link #draftVacancy()} but with TWO week-off days, so a reorder-only update has something non-trivial to reorder. */
    private Vacancy draftVacancyWithTwoWeekOffDays() {
        return new Vacancy("VAC0000005", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY", "SATURDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, null, null, false, true, null, null);
    }

    /** Like {@link #draftVacancy()} but with a caller-chosen {@code bonusPercent} - needed to construct a vacancy with {@code bonusPercent = ZERO} ("set" per {@code VacancyService.publish}'s own Javadoc) rather than {@code null} ("not set"). */
    private Vacancy vacancyWithBonusPercent(BigDecimal bonusPercent) {
        return new Vacancy("VAC0000006", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, null, null, null, PayoutFrequency.WEEKLY, bonusPercent, null,
                false, null, null, false, true, null, null);
    }

    private void publishFixture(Vacancy vacancy) {
        vacancy.publish(clock.instant(), new BigDecimal("500.00"), new BigDecimal("13.00"), new BigDecimal("3.25"),
                new BigDecimal("4.81"), new BigDecimal("773.34"));
    }

    private void stubForUpdate(Vacancy vacancy) {
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.of(vacancy));
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private void stubNamesHappyPath() {
        CompanySummary company = new CompanySummary(companyId, "CMP0000001", "Acme Builders", UUID.randomUUID());
        DesignationSummary designation = new DesignationSummary(designationId, "Helper", skillCategoryId);
        when(companyLookup.getExisting(any())).thenReturn(Map.of(companyId, company));
        when(designationLookup.get(any())).thenReturn(designation);
        when(designationLookup.getExisting(any())).thenReturn(Map.of(designationId, designation));
    }

    private void stubPayrollRate(LegacyStatutoryRate rate, String value) {
        when(payrollRateLookup.getRateValue(eq(rate), any())).thenReturn(new BigDecimal(value));
    }

    private void stubSetting(PayrollSettingKey key, String value) {
        when(payrollSettingLookup.getNumber(eq(key), any())).thenReturn(new BigDecimal(value));
    }

    /** The night shift window's starting value (V70): every publish reads it once its earlier checks pass. */
    @BeforeEach
    void stubNightShiftWindowAndSwitches() {
        when(payrollSettingLookup.getNightShiftWindow(any()))
                .thenReturn(new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)));
        // Every designation statutory switch On unless a test says otherwise ("no row = On").
        when(designationStatutoryLookup.switchesOn(any(), any())).thenReturn(DesignationStatutorySwitches.allOn());
    }

    private void stubSwitchOff(String categoryCode) {
        when(designationStatutoryLookup.switchesOn(eq(designationId), any()))
                .thenReturn(new DesignationStatutorySwitches(Set.of(categoryCode)));
    }

    private void stubMonthDaysAndHours() {
        stubSetting(PayrollSettingKey.SALARY_MIN_WAGE_CHECK_DAYS, "26");
        stubSetting(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS, "8");
    }

    /** Minimum wage resolves to a 500.00/day floor; also stubs the two payroll constants (month-days/day-hours) every hourly-equivalent conversion needs, and the real V49-seeded excluded-component set (BONUS, EL). */
    private void stubMinimumWagePasses() {
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.of(stateId));
        when(minimumWageRateLookup.resolve(eq(stateId), eq(skillCategoryId), any()))
                .thenReturn(Optional.of(new MinimumWageRateSummary(UUID.randomUUID(), new BigDecimal("500.00"), LocalDate.of(2020, 1, 1))));
        stubMonthDaysAndHours();
        when(payComponentLookup.wageBaseExcludedComponentCodes(any())).thenReturn(Set.of("BONUS", "EL"));
    }

    /** Every payroll rate publish/costPreview might resolve beyond the minimum-wage ones above - the real V49-seeded values. */
    private void stubAllPayrollRatesPresent() {
        stubSetting(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, "8.33");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT, "3.67");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT, "8.33");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EDLI_PERCENT, "0.5");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_PF_ADMIN_PERCENT, "0.5");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT, "3.25");
        stubPayrollRate(LegacyStatutoryRate.GRATUITY_PERCENT, "4.81");
        stubPayrollRate(LegacyStatutoryRate.PF_WAGE_CEILING, "15000.00");
    }

    /** A full-replace update command that matches every one of {@code v}'s current persisted values exactly - applying it is always a no-op. */
    private UpdateVacancyCommand updateCommandFrom(Vacancy v) {
        return new UpdateVacancyCommand(
                v.getDesignationId(), v.getCompanyAddressId(), v.getVacancyType(),
                v.getShiftStartTime(), v.getShiftEndTime(), v.getLunchDurationMinutes(),
                v.isLunchPaid(), v.isFoodProvided(), List.of(v.getWeekOffDays()),
                v.isOvertimeAllowed(), v.getOvertimeRateMultiplier(), v.getOvertimeMinimumHours(), v.getOvertimeBase(),
                v.getPayoutFrequency(), v.getBonusPercent(), v.getElAmount(), v.isTransportSafetyConfirmed(),
                v.getStartDate(), v.getTrialPeriodDays(), v.getTrialPeriodHours(), v.isTrialPeriodPaid(),
                v.isAutoRefillEnabled(), v.getMinimumRating(), v.getNightAllowanceAmount(),
                v.getPayRate(), v.getHeadcountRequired(), v.getEndDate());
    }

    private UpdateVacancyCommand withVacancyType(Vacancy v, VacancyType type) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), type, b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withStartDate(Vacancy v, LocalDate startDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), startDate,
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withPayRate(Vacancy v, BigDecimal payRate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), payRate, b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withHeadcountRequired(Vacancy v, int headcountRequired) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), headcountRequired, b.endDate());
    }

    private UpdateVacancyCommand withEndDate(Vacancy v, LocalDate endDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), endDate);
    }

    private UpdateVacancyCommand withLunchPaid(Vacancy v, boolean lunchPaid) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), lunchPaid, b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withWeekOffDays(Vacancy v, List<String> weekOffDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), weekOffDays,
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withBonusPercent(Vacancy v, BigDecimal bonusPercent) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), bonusPercent, b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodDays(Vacancy v, Integer trialPeriodDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                trialPeriodDays, b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodHours(Vacancy v, Integer trialPeriodHours) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), trialPeriodHours, b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withMinimumRating(Vacancy v, BigDecimal minimumRating) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                minimumRating, b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withOvertimeMinimumHours(Vacancy v, Integer overtimeMinimumHours) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), overtimeMinimumHours, b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withAutoRefillEnabled(Vacancy v, boolean autoRefillEnabled) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.overtimeRateMultiplier(), b.overtimeMinimumHours(), b.overtimeBase(),
                b.payoutFrequency(), b.bonusPercent(), b.elAmount(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), autoRefillEnabled,
                b.minimumRating(), b.nightAllowanceAmount(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private CreateVacancyCommand createCommand() {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, null, null, false, true, null, null);
    }

    /** Like {@link #createCommand()} but with a caller-chosen {@code vacancyType}/{@code trialPeriodDays}/{@code trialPeriodHours} - needed for {@code validateTrialPeriodCaps} tests. */
    private CreateVacancyCommand createCommand(VacancyType vacancyType, Integer trialPeriodDays, Integer trialPeriodHours) {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, vacancyType,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, trialPeriodDays, trialPeriodHours, false, true, null, null);
    }

    // ---- create(): cross-module validation ---------------------------------------------------------

    @Test
    void create_withInactiveOrUnknownCompany_throwsValidation() {
        when(companyLookup.isActive(companyId)).thenReturn(false);

        assertThatThrownBy(() -> service().create(createCommand()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("inactive company");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_withAddressNotBelongingToCompany_throwsValidation() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(false);

        assertThatThrownBy(() -> service().create(createCommand()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("does not belong");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_withUnknownDesignation_throwsValidation() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(false);

        assertThatThrownBy(() -> service().create(createCommand()))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("designation");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_withInvalidWeekOffDayName_throwsValidation() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        CreateVacancyCommand command = new CreateVacancyCommand(companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("FUNDAY"), false, null, null, null, PayoutFrequency.WEEKLY, new BigDecimal("8.33"), null,
                false, null, null, false, true, null, null);

        assertThatThrownBy(() -> service().create(command))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("FUNDAY");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_happyPath_generatesVacancyCodeAndStartsAsDraftWithZeroHeadcountFilled() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        when(vacancies.nextVacancyCodeSequenceValue()).thenReturn(7L);
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        stubNamesHappyPath();

        VacancyView view = service().create(createCommand());

        assertThat(view.vacancyCode()).isEqualTo("VAC0000007");
        assertThat(view.status()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(view.headcountFilled()).isZero();
        assertThat(view.autoRefillEnabled()).isTrue();
        verify(statusHistory).save(any());
    }

    // ---- create(): trial-period length caps (TRIAL_MAX_DAYS_SALARY / TRIAL_MAX_HOURS_OTHER) ----------

    @Test
    void create_salaryVacancy_trialPeriodDaysExceedsCap_throwsBusinessRuleException() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2.0");

        assertThatThrownBy(() -> service().create(createCommand(VacancyType.SALARY, 3, null)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("trialPeriodDays");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_salaryVacancy_trialPeriodDaysAtCap_succeeds() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        when(vacancies.nextVacancyCodeSequenceValue()).thenReturn(1L);
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2.0");

        assertThatCode(() -> service().create(createCommand(VacancyType.SALARY, 2, null)))
                .doesNotThrowAnyException();
    }

    @Test
    void create_nonSalaryVacancy_trialPeriodHoursExceedsCap_throwsBusinessRuleException() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatThrownBy(() -> service().create(createCommand(VacancyType.DAILY, null, 5)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("trialPeriodHours");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_nonSalaryVacancy_trialPeriodHoursAtCap_succeeds() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        when(vacancies.nextVacancyCodeSequenceValue()).thenReturn(1L);
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatCode(() -> service().create(createCommand(VacancyType.DAILY, null, 4)))
                .doesNotThrowAnyException();
    }

    @Test
    void create_salaryVacancy_trialPeriodHoursIsIgnoredByTheCapCheck_sinceSalaryUsesTrialPeriodDaysInstead() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        when(vacancies.nextVacancyCodeSequenceValue()).thenReturn(1L);
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        stubNamesHappyPath();
        // No TRIAL_MAX_HOURS_OTHER stub at all - if the check wrongly validated hours for SALARY too,
        // the unstubbed lookup would return null and this would NPE instead of succeeding.

        assertThatCode(() -> service().create(createCommand(VacancyType.SALARY, null, 999)))
                .doesNotThrowAnyException();
    }

    // ---- update(): Tier 1 - locks the instant status first becomes PUBLISHED ------------------------

    @Test
    void update_tier1Field_whileDraft_isFreelyEditable() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withVacancyType(vacancy, VacancyType.HOURLY)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getVacancyType()).isEqualTo(VacancyType.HOURLY);
    }

    @Test
    void update_tier1Field_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withVacancyType(vacancy, VacancyType.HOURLY)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("vacancyType");
        assertThat(vacancy.getVacancyType()).isEqualTo(VacancyType.DAILY);
    }

    @Test
    void update_tier1Field_oncePublished_resubmittingSameValue_isNoOpNotAnError() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), updateCommandFrom(vacancy)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getVacancyType()).isEqualTo(VacancyType.DAILY);
    }

    // ---- update(): Tier 1 - more fields tested both ways, so the tier's enforcement isn't proven by a
    // single representative field alone (lunchPaid: boolean; weekOffDays: order-independent array;
    // bonusPercent: BigDecimal, including the scale-invariant no-op; overtimeMinimumHours: the new field) -

    @Test
    void update_tier1Field_lunchPaid_whileDraft_isFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // lunchPaid = true
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withLunchPaid(vacancy, false)))
                .doesNotThrowAnyException();
        assertThat(vacancy.isLunchPaid()).isFalse();
    }

    @Test
    void update_tier1Field_lunchPaid_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy(); // lunchPaid = true
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withLunchPaid(vacancy, false)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("lunchPaid");
        assertThat(vacancy.isLunchPaid()).isTrue();
    }

    @Test
    void update_tier1Field_weekOffDays_whileDraft_isFreelyEditable() {
        Vacancy vacancy = draftVacancyWithTwoWeekOffDays(); // {SUNDAY, SATURDAY}
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withWeekOffDays(vacancy, List.of("SUNDAY"))))
                .doesNotThrowAnyException();
        assertThat(vacancy.getWeekOffDays()).containsExactly("SUNDAY");
    }

    @Test
    void update_tier1Field_weekOffDays_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancyWithTwoWeekOffDays(); // {SUNDAY, SATURDAY}
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withWeekOffDays(vacancy, List.of("SUNDAY"))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("weekOffDays");
        assertThat(vacancy.getWeekOffDays()).containsExactlyInAnyOrder("SUNDAY", "SATURDAY");
    }

    @Test
    void update_tier1Field_weekOffDays_oncePublished_reorderedSameDays_isNoOpNotAnError() {
        // Same two days, submitted in the opposite order - rejectIfWeekOffDaysChanged compares as
        // order-independent SETS (see VacancyService's own Javadoc on that method), so this must succeed.
        Vacancy vacancy = draftVacancyWithTwoWeekOffDays(); // {SUNDAY, SATURDAY}
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withWeekOffDays(vacancy, List.of("SATURDAY", "SUNDAY"))))
                .doesNotThrowAnyException();
    }

    @Test
    void update_tier1Field_bonusPercent_whileDraft_isFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // bonusPercent = 8.33
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withBonusPercent(vacancy, new BigDecimal("10.00"))))
                .doesNotThrowAnyException();
        assertThat(vacancy.getBonusPercent()).isEqualByComparingTo("10.00");
    }

    @Test
    void update_tier1Field_bonusPercent_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy(); // bonusPercent = 8.33
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withBonusPercent(vacancy, new BigDecimal("10.00"))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("bonusPercent");
        assertThat(vacancy.getBonusPercent()).isEqualByComparingTo("8.33");
    }

    @Test
    void update_tier1Field_bonusPercent_oncePublished_sameValueDifferentScale_isNoOpNotAnError() {
        // "8.330" is the SAME value as the persisted "8.33", merely a different BigDecimal scale -
        // rejectIfBigDecimalChanged compares via compareTo, never Objects.equals (see its own Javadoc),
        // so this must be a no-op, not a rejection.
        Vacancy vacancy = draftVacancy(); // bonusPercent = 8.33
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withBonusPercent(vacancy, new BigDecimal("8.330"))))
                .doesNotThrowAnyException();
    }

    @Test
    void update_tier1Field_overtimeMinimumHours_whileDraft_isFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // overtimeMinimumHours = null
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withOvertimeMinimumHours(vacancy, 8)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getOvertimeMinimumHours()).isEqualTo(8);
    }

    @Test
    void update_tier1Field_overtimeMinimumHours_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withOvertimeMinimumHours(vacancy, 8)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("overtimeMinimumHours");
    }

    // ---- update(): Tier 2 - locks only once PUBLISHED and firstApplicantAt is set -------------------

    @Test
    void update_tier2Field_publishedButNoApplicantYet_isStillFreelyEditable() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy); // firstApplicantAt stays null
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        LocalDate newStart = vacancy.getStartDate().plusDays(5);
        assertThatCode(() -> service().update(UUID.randomUUID(), withStartDate(vacancy, newStart)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getStartDate()).isEqualTo(newStart);
    }

    @Test
    void update_tier2Field_oncePublishedAndFirstApplicantSet_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        vacancy.markFirstApplicant(clock.instant());
        stubForUpdate(vacancy);

        LocalDate newStart = vacancy.getStartDate().plusDays(5);
        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withStartDate(vacancy, newStart)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("startDate");
    }

    @Test
    void update_tier2Field_oncePublishedAndFirstApplicantSet_resubmittingSameValue_isNoOpNotAnError() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        vacancy.markFirstApplicant(clock.instant());
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), updateCommandFrom(vacancy)))
                .doesNotThrowAnyException();
    }

    // ---- update(): Tier 2 - more fields tested both ways (trialPeriodDays: Integer; minimumRating:
    // BigDecimal; autoRefillEnabled: the new field), so the tier's enforcement isn't proven by startDate
    // alone -------------------------------------------------------------------------------------------

    @Test
    void update_tier2Field_trialPeriodDays_publishedButNoApplicantYet_isStillFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // trialPeriodDays = null, firstApplicantAt stays null
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withTrialPeriodDays(vacancy, 30)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getTrialPeriodDays()).isEqualTo(30);
    }

    @Test
    void update_tier2Field_trialPeriodDays_oncePublishedAndFirstApplicantSet_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        vacancy.markFirstApplicant(clock.instant());
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodDays(vacancy, 30)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("trialPeriodDays");
    }

    // ---- update(): trial-period length caps enforced even while TIER2 is still unlocked (closes the
    // gap a publish()-only check would leave open - see VacancyService.validateTrialPeriodCaps's Javadoc) -

    @Test
    void update_nonSalaryVacancy_trialPeriodHours_publishedButNoApplicantYet_pastTheCap_isRejected() {
        Vacancy vacancy = draftVacancy(); // DAILY, trialPeriodHours = null, firstApplicantAt stays null
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodHours(vacancy, 5)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("trialPeriodHours");
    }

    @Test
    void update_nonSalaryVacancy_trialPeriodHours_publishedButNoApplicantYet_atCap_succeeds() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatCode(() -> service().update(UUID.randomUUID(), withTrialPeriodHours(vacancy, 4)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getTrialPeriodHours()).isEqualTo(4);
    }

    @Test
    void update_tier2Field_minimumRating_publishedButNoApplicantYet_isStillFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // minimumRating = null, firstApplicantAt stays null
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withMinimumRating(vacancy, new BigDecimal("3.5"))))
                .doesNotThrowAnyException();
        assertThat(vacancy.getMinimumRating()).isEqualByComparingTo("3.5");
    }

    @Test
    void update_tier2Field_minimumRating_oncePublishedAndFirstApplicantSet_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        vacancy.markFirstApplicant(clock.instant());
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withMinimumRating(vacancy, new BigDecimal("3.5"))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("minimumRating");
    }

    @Test
    void update_tier2Field_autoRefillEnabled_publishedButNoApplicantYet_isStillFreelyEditable() {
        Vacancy vacancy = draftVacancy(); // autoRefillEnabled = true, firstApplicantAt stays null
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withAutoRefillEnabled(vacancy, false)))
                .doesNotThrowAnyException();
        assertThat(vacancy.isAutoRefillEnabled()).isFalse();
    }

    @Test
    void update_tier2Field_autoRefillEnabled_oncePublishedAndFirstApplicantSet_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        vacancy.markFirstApplicant(clock.instant());
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withAutoRefillEnabled(vacancy, false)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("autoRefillEnabled");
        assertThat(vacancy.isAutoRefillEnabled()).isTrue();
    }

    // ---- update(): directional constraints (payRate/headcountRequired/endDate) ----------------------

    @Test
    void update_payRate_decreaseOncePublished_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withPayRate(vacancy, vacancy.getPayRate().subtract(BigDecimal.ONE))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payRate");
    }

    @Test
    void update_payRate_increaseOncePublished_isAllowed() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        BigDecimal increased = vacancy.getPayRate().add(BigDecimal.TEN);
        assertThatCode(() -> service().update(UUID.randomUUID(), withPayRate(vacancy, increased)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getPayRate()).isEqualByComparingTo(increased);
    }

    @Test
    void update_headcountRequired_decreaseOncePublished_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, vacancy.getHeadcountRequired() - 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("headcountRequired");
    }

    @Test
    void update_headcountRequired_increaseOncePublished_isAllowed() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, vacancy.getHeadcountRequired() + 2)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getHeadcountRequired()).isEqualTo(7);
    }

    // ---- update(): headcountRequired can never be set below headcountFilled - an absolute floor in
    // EVERY status, not only once published (see VacancyService.update's own comment on this check).
    // headcountFilled has no public mutator this phase (always 0 - see Vacancy's class Javadoc), so
    // ReflectionTestUtils is used to put the entity into the Phase-2 state this guard is really for. ---

    @Test
    void update_headcountRequired_belowHeadcountFilled_whileDraft_isRejected() {
        Vacancy vacancy = draftVacancy(); // headcountRequired = 5
        ReflectionTestUtils.setField(vacancy, "headcountFilled", 3);
        stubForUpdate(vacancy);

        // While DRAFT there is no increase-only restriction at all - 2 is a perfectly legal decrease
        // from 5, EXCEPT that it falls below the 3 workers already filled, which this floor forbids
        // regardless of status.
        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, 2)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already filled");
        assertThat(vacancy.getHeadcountRequired()).isEqualTo(5);
    }

    @Test
    void update_headcountRequired_equalToHeadcountFilled_whileDraft_isAllowed() {
        // "never BELOW headcountFilled" - exactly equal to it is the permitted boundary.
        Vacancy vacancy = draftVacancy(); // headcountRequired = 5
        ReflectionTestUtils.setField(vacancy, "headcountFilled", 3);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, 3)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getHeadcountRequired()).isEqualTo(3);
    }

    @Test
    void update_endDate_movedEarlierOncePublished_isRejected() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withEndDate(vacancy, vacancy.getEndDate().minusDays(1))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("endDate");
    }

    @Test
    void update_endDate_extendedOncePublished_isAllowed() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        LocalDate extended = vacancy.getEndDate().plusDays(10);
        assertThatCode(() -> service().update(UUID.randomUUID(), withEndDate(vacancy, extended)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getEndDate()).isEqualTo(extended);
    }

    // ---- update(): end-date extension overlap check (governing spec Sec 6.5 - "a worker whose extended
    // days overlap another booking keeps his old end date; his slot refills after it") -------------------

    private VacancyApplication activeApplicationOn(UUID vacancyId, UUID workerId) {
        return new VacancyApplication(vacancyId, workerId, UUID.randomUUID(), clock.instant());
    }

    /** The overlap check compares against {@code vacancy.getId()} (set by JPA on a real loaded row) - a freshly-constructed test fixture never has one, so every overlap test must stamp it to match the id {@code service().update(...)} is called with. */
    private void stubVacancyId(Vacancy vacancy, UUID vacancyId) {
        ReflectionTestUtils.setField(vacancy, "id", vacancyId);
    }

    private VacancyAssignmentSummary otherActiveAssignment(UUID otherVacancyId, UUID workerId, LocalDate otherStart, LocalDate otherEnd) {
        return new VacancyAssignmentSummary(UUID.randomUUID(), otherVacancyId, workerId, UUID.randomUUID(), true,
                otherStart.atStartOfDay(clock.getZone()).toInstant(), VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(17, 0),
                Set.of(), new BigDecimal("600.00"), null, null, false, null, null, null, PayoutFrequency.WEEKLY, null, null,
                false, true, otherEnd, null, null);
    }

    @Test
    void update_endDateExtension_noActiveWorkers_doesNotCallEndAssignment() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of());

        service().update(UUID.randomUUID(), withEndDate(vacancy, vacancy.getEndDate().plusDays(10)));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_activeWorkerWithNoOtherAssignment_isNotEnded() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of());

        service().update(vacancyId, withEndDate(vacancy, vacancy.getEndDate().plusDays(10)));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_activeWorkerWithNonOverlappingOtherAssignment_isNotEnded() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate(); // 2026-12-31
        LocalDate extended = originalEnd.plusDays(10); // 2027-01-10
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        UUID otherVacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        // The other booking ends well BEFORE the extended window even starts (originalEnd + 1) - no overlap.
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherActiveAssignment(otherVacancyId, workerId, originalEnd.minusDays(30), originalEnd.minusDays(5))));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_activeWorkerWithOverlappingOtherAssignment_endsThatWorkersAssignment() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate(); // 2026-12-31
        LocalDate extended = originalEnd.plusDays(10); // 2027-01-10
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        UUID otherVacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        // The other booking starts (originalEnd + 3) - squarely inside the extended window (originalEnd+1 .. extended).
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherActiveAssignment(otherVacancyId, workerId, originalEnd.plusDays(3), originalEnd.plusDays(20))));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService).endAssignment(vacancyId, workerId, AssignmentEndedReason.EXTENSION_CONFLICT);
    }

    @Test
    void update_endDateExtension_otherAssignmentOnTheSameVacancy_isIgnored_neverSelfConflicts() {
        // VacancyAssignmentSummary.vacancyId() equal to the vacancy being updated must never count as an
        // "other booking" - that would spuriously end every active worker on every extension.
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate();
        LocalDate extended = originalEnd.plusDays(10);
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        // Same vacancyId as the one being extended - must be ignored, even though its dates would otherwise overlap.
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherActiveAssignment(vacancyId, workerId, originalEnd.plusDays(3), originalEnd.plusDays(20))));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_inactiveOtherAssignment_isIgnored() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate();
        LocalDate extended = originalEnd.plusDays(10);
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        UUID otherVacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        VacancyAssignmentSummary inactiveOverlapping = new VacancyAssignmentSummary(otherApplicationId, otherVacancyId,
                workerId, UUID.randomUUID(), false /* NOT active */, originalEnd.plusDays(3).atStartOfDay(clock.getZone()).toInstant(),
                VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(17, 0), Set.of(), new BigDecimal("600.00"), null, null,
                false, null, null, null, PayoutFrequency.WEEKLY, null, null, false, true, originalEnd.plusDays(20), null, null);
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId, inactiveOverlapping));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_multipleActiveWorkers_onlyTheConflictingOneIsEnded() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate();
        LocalDate extended = originalEnd.plusDays(10);
        UUID vacancyId = UUID.randomUUID();
        UUID conflictingWorkerId = UUID.randomUUID();
        UUID cleanWorkerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        UUID otherVacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, conflictingWorkerId), activeApplicationOn(vacancyId, cleanWorkerId)));
        when(assignmentLookup.applicationIdsForWorker(conflictingWorkerId)).thenReturn(List.of(otherApplicationId));
        when(assignmentLookup.applicationIdsForWorker(cleanWorkerId)).thenReturn(List.of());
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherActiveAssignment(otherVacancyId, conflictingWorkerId, originalEnd.plusDays(3), originalEnd.plusDays(20))));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService, times(1)).endAssignment(any(), any(), any());
        verify(assignmentEndingService).endAssignment(vacancyId, conflictingWorkerId, AssignmentEndedReason.EXTENSION_CONFLICT);
        verify(assignmentEndingService, never()).endAssignment(vacancyId, cleanWorkerId, AssignmentEndedReason.EXTENSION_CONFLICT);
    }

    @Test
    void update_endDate_noOpResubmit_neverChecksForExtensionConflicts() {
        // Resubmitting the SAME endDate is not an extension at all - the overlap check must not even query.
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(UUID.randomUUID(), updateCommandFrom(vacancy));

        verify(applications, never()).findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), any());
        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_unknownVacancy_throwsResourceNotFound() {
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), updateCommandFrom(draftVacancy())))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- publish(): must currently be DRAFT ----------------------------------------------------------

    @Test
    void publish_whenNotDraft_throwsBusinessRule() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("DRAFT");
        verify(vacancies, never()).save(any());
    }

    // ---- publish(): minimum wage resolution + floor ---------------------------------------------------

    @Test
    void publish_noMinimumWageRateConfigured_throwsBusinessRule() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.of(stateId));
        when(minimumWageRateLookup.resolve(eq(stateId), eq(skillCategoryId), any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("minimum wage");
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_designationWithNoSkillCategoryAssigned_throwsBusinessRule_withoutCallingMinimumWageLookup() {
        // A distinct code path from the test above: designation.skillCategoryId() == null short-circuits
        // to "no rate configured" WITHOUT ever calling minimumWageRateLookup.resolve (see
        // VacancyService.publish's own Javadoc: "Missing entirely (including a designation with no skill
        // category assigned - nothing to resolve a rate against)").
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", null));
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.of(stateId));

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("minimum wage");
        verify(minimumWageRateLookup, never()).resolve(any(), any(), any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_cannotResolveCompanyAddressState_throwsBusinessRule() {
        // addressStateIdIfBelongsToCompany can legitimately return empty (e.g. the address's own
        // stateId is simply unset) - this is required config, so it must fail closed exactly like a
        // missing rate, never be silently treated as "no state filter".
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("state");
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_payRateBelowMinimumWageFloor_forDailyType_throwsBusinessRule() {
        Vacancy vacancy = draftVacancy(); // payRate 600.00, DAILY
        stubForUpdate(vacancy);
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        when(companyLookup.addressStateIdIfBelongsToCompany(companyId, companyAddressId)).thenReturn(Optional.of(stateId));
        when(minimumWageRateLookup.resolve(eq(stateId), eq(skillCategoryId), any()))
                .thenReturn(Optional.of(new MinimumWageRateSummary(UUID.randomUUID(), new BigDecimal("700.00"), LocalDate.of(2020, 1, 1))));
        stubMonthDaysAndHours();
        when(payComponentLookup.wageBaseExcludedComponentCodes(any())).thenReturn(Set.of("BONUS", "EL"));

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the minimum wage");
    }

    // ---- publish(): minimum-wage check now runs for every VacancyType - SALARY/HOURLY hard-block just
    // like DAILY; PIECE_RATE never hard-blocks (informational only) --------------------------------------

    @Test
    void publish_salaryType_belowHourlyEquivalentFloor_isHardBlocked() {
        // 100.00/month is absurdly low once converted to an hourly equivalent (100/26/8 ~= 0.48/hour) -
        // SALARY is NO LONGER exempt from this check (closing the Phase 1 gap VacancyType's own Javadoc
        // used to flag).
        Vacancy vacancy = salaryVacancy(new BigDecimal("100.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the minimum wage");
    }

    @Test
    void publish_hourlyType_belowFloor_isHardBlocked() {
        Vacancy vacancy = hourlyVacancy(new BigDecimal("10.00")); // 10.00/hour < the 500/8 = 62.50/hour floor
        stubForUpdate(vacancy);
        stubMinimumWagePasses();

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the minimum wage");
    }

    @Test
    void publish_pieceRateType_belowFloor_neverHardBlocks_andSurfacesInformationalHourlyEquivalent() {
        Vacancy vacancy = pieceRateVacancy(new BigDecimal("1.00")); // absurdly low - would fail every other type
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        // PIECE_RATE's hourly-equivalent is the raw rate, unchanged (flagged assumption - see
        // VacancyCostCalculator's own class Javadoc): no bonus/EL is set on this fixture, so it equals payRate.
        assertThat(view.hourlyEquivalentWageBase()).isEqualByComparingTo("1.00");
    }

    @Test
    void publish_hourlyType_atOrAboveFloor_succeeds() {
        Vacancy vacancy = hourlyVacancy(new BigDecimal("100.00")); // 100.00/hour >= the 62.50/hour floor
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();

        assertThatCode(() -> service().publish(UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_bonusPercentNotSet_statutoryMinBonusMissing_doesNotBlockPublish() {
        // bonusPercent is null ("not set") - the entire statutory-bonus-floor check must be skipped, so
        // a missing STATUTORY_MIN_BONUS_PERCENT rate must NOT block this publish. A comfortably high
        // SALARY payRate (well above the 62.50/hour floor once converted) so the (now-universal)
        // minimum-wage check itself does not also block this publish for an unrelated reason.
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT, "3.67");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT, "8.33");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_EDLI_PERCENT, "0.5");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_PF_ADMIN_PERCENT, "0.5");
        stubPayrollRate(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT, "3.25");
        stubPayrollRate(LegacyStatutoryRate.GRATUITY_PERCENT, "4.81");
        stubPayrollRate(LegacyStatutoryRate.PF_WAGE_CEILING, "15000.00");
        stubNamesHappyPath();
        // STATUTORY_MIN_BONUS_PERCENT is deliberately left unstubbed - the verify(never()) below proves
        // the check is truly skipped, not merely coincidentally tolerant.

        assertThatCode(() -> service().publish(UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        verify(payrollSettingLookup, never()).getNumber(eq(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT), any());
    }

    @Test
    void publish_bonusPercentSet_statutoryMinBonusRateNotConfigured_propagatesPayrollRateNotConfigured() {
        // A missing PAYROLL rate is a configuration gap (see PayrollRateNotConfiguredException's own
        // Javadoc), deliberately a different exception/HTTP status than a plain business-rule rejection.
        Vacancy vacancy = draftVacancy(); // bonusPercent = 8.33 (set)
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        when(payrollSettingLookup.getNumber(eq(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT), any()))
                .thenThrow(new PayrollRateNotConfiguredException("not configured"));

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(PayrollRateNotConfiguredException.class);
    }

    @Test
    void publish_bonusPercentBelowStatutoryFloor_throwsBusinessRule() {
        Vacancy vacancy = lowBonusVacancy(); // bonus 5.00% < 8.33% floor
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubSetting(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, "8.33");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the statutory minimum bonus");
    }

    @Test
    void publish_bonusPercentZero_isTreatedAsSetAndRejectedIfBelowStatutoryFloor() {
        // "If bonusPercent is set (non-null; zero counts as 'set')" - see VacancyService.publish's own
        // Javadoc. BigDecimal.ZERO is non-null, so (unlike the test above) the floor check DOES run, and
        // 0.00% is below any realistic statutory floor.
        Vacancy vacancy = vacancyWithBonusPercent(BigDecimal.ZERO);
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubSetting(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, "8.33");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("below the statutory minimum bonus");
    }

    // ---- publish(): designation-gated employer PF/ESIC/gratuity - each individually zero (and never
    // even resolved) when that designation switch is disabled --------------------------------------------

    @Test
    void publish_designationPfDisabled_employerPfIsZeroAndNeverResolved() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        stubSwitchOff(DesignationStatutorySwitches.EPF);

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.costPfPercentUsed()).isEqualByComparingTo("0.00");
        assertThat(view.costEsiPercentUsed()).isEqualByComparingTo("3.25");
        assertThat(view.costGratuityPercentUsed()).isEqualByComparingTo("4.81");
        verify(payrollRateLookup, never()).getRateValue(eq(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT), any());
        verify(payrollRateLookup, never()).getRateValue(eq(LegacyStatutoryRate.EMPLOYER_EPS_PERCENT), any());
    }

    @Test
    void publish_designationEsicDisabled_employerEsiIsZeroAndNeverResolved() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        stubSwitchOff(DesignationStatutorySwitches.ESIC);

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.costPfPercentUsed()).isEqualByComparingTo("13.00");
        assertThat(view.costEsiPercentUsed()).isEqualByComparingTo("0.00");
        assertThat(view.costGratuityPercentUsed()).isEqualByComparingTo("4.81");
        verify(payrollRateLookup, never()).getRateValue(eq(LegacyStatutoryRate.EMPLOYER_ESIC_PERCENT), any());
    }

    @Test
    void publish_designationGratuityDisabled_gratuityIsZeroAndNeverResolved() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        stubSwitchOff(DesignationStatutorySwitches.GRATUITY);

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.costPfPercentUsed()).isEqualByComparingTo("13.00");
        assertThat(view.costEsiPercentUsed()).isEqualByComparingTo("3.25");
        assertThat(view.costGratuityPercentUsed()).isEqualByComparingTo("0.00");
        verify(payrollRateLookup, never()).getRateValue(eq(LegacyStatutoryRate.GRATUITY_PERCENT), any());
    }

    @Test
    void publish_designationPfEnabled_missingEmployerSubRate_propagatesPayrollRateNotConfigured() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubSetting(PayrollSettingKey.STATUTORY_MIN_BONUS_PERCENT, "8.33");
        // EMPLOYER_EPF_PERCENT (the first of the four PF sub-rates) deliberately left unstubbed.
        when(payrollRateLookup.getRateValue(eq(LegacyStatutoryRate.EMPLOYER_EPF_PERCENT), any()))
                .thenThrow(new PayrollRateNotConfiguredException("not configured"));

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(PayrollRateNotConfiguredException.class);
    }

    // ---- publish(): PF wage ceiling - applied only to the PF base, never ESI/gratuity -------------------

    @Test
    void publish_payRateAboveCeiling_employerPfCappedButPercentStoredAsIs() {
        // 20000.00 SALARY > the 15000.00 ceiling - employerPf (rupee) is capped, but the STORED
        // costPfPercentUsed is still the plain configured percent (13.00), never the effective/capped one.
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.costPfPercentUsed()).isEqualByComparingTo("13.00");
        // rate=20000.00, bonus=0, el=0, employerPf=15000.00x13%=1950.00, employerEsi=20000x3.25%=650.00,
        // gratuity=20000x4.81%=962.00 -> subtotal=23562.00.
        assertThat(view.costBeforeFeePerWorkerSnapshot()).isEqualByComparingTo("23562.00");
    }

    // ---- publish(): gross-pay cap (SALARY/DAILY only, compared on a DAILY basis) - WARN surfaces a
    // warning and still publishes; BLOCK rejects; HOURLY/PIECE_RATE never trigger it at all ------------

    @Test
    void publish_grossPayExceedsCap_warnEnforcement_publishesWithWarning() {
        // SALARY 20000.00/month / standardMonthDays(26) = 769.23/day (rounded) - exceeds this 700.00/day cap.
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00")); // bonusPercent/elAmount both null
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId))
                .thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId, new BigDecimal("700.00")));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any())).thenReturn("WARN");

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).isNotEmpty();
        assertThat(view.warnings().get(0)).contains("gross pay cap").contains("per day");
    }

    @Test
    void publish_grossPayExceedsCap_blockEnforcement_rejectsPublish() {
        // Same daily-equivalent math as the WARN case above: 769.23/day > this 700.00/day cap.
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        when(designationLookup.get(designationId))
                .thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId, new BigDecimal("700.00")));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any())).thenReturn("BLOCK");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("gross pay cap")
                .hasMessageContaining("per day");
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_grossPayWithinCap_enforcementSettingNeverResolved() {
        // 769.23/day is comfortably under this 2000.00/day cap - no warning, enforcement setting untouched.
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId))
                .thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId, new BigDecimal("2000.00")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.warnings()).isEmpty();
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any());
    }

    @Test
    void publish_hourlyType_neverAppliesGrossPayCap_regardlessOfPayRate() {
        // Sky-high pay rate + a tiny cap - if the check applied at all to HOURLY, this would trip it.
        Vacancy vacancy = hourlyVacancy(new BigDecimal("100000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId))
                .thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId, new BigDecimal("1.00")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).isEmpty();
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any());
    }

    @Test
    void publish_pieceRateType_neverAppliesGrossPayCap_regardlessOfPayRate() {
        Vacancy vacancy = pieceRateVacancy(new BigDecimal("100000.00"));
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();
        when(designationLookup.get(designationId))
                .thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId, new BigDecimal("1.00")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).isEmpty();
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any());
    }

    // ---- publish(): night-shift / transport-safety gate -----------------------------------------------

    @Test
    void publish_nightShiftWithoutTransportSafetyConfirmed_throwsBusinessRule() {
        Vacancy vacancy = nightShiftVacancy(false);
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("night-shift");
    }

    @Test
    void publish_nightShiftWithTransportSafetyConfirmed_succeeds() {
        Vacancy vacancy = nightShiftVacancy(true);
        stubForUpdate(vacancy);
        stubMinimumWagePasses();
        stubAllPayrollRatesPresent();
        stubNamesHappyPath();

        assertThatCode(() -> service().publish(UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    // ---- publish(): happy path - snapshot stamping + status history -----------------------------------

    @Test
    void publish_happyPath_stampsSnapshotValuesAndWritesStatusHistory() {
        Vacancy vacancy = draftVacancy(); // payRate 600.00, DAILY, bonus 8.33
        stubForUpdate(vacancy);
        stubMinimumWagePasses(); // minWage 500.00/day <= the hourly-equivalent wage base - passes
        stubAllPayrollRatesPresent(); // PF sub-rates sum 13.00, ESI 3.25, gratuity 4.81
        stubNamesHappyPath();

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(vacancy.getPublishedAt()).isNotNull();
        assertThat(vacancy.getMinimumWageRateSnapshot()).isEqualByComparingTo("500.00");
        assertThat(vacancy.getCostPfPercentUsed()).isEqualByComparingTo("13.00");
        assertThat(vacancy.getCostEsiPercentUsed()).isEqualByComparingTo("3.25");
        assertThat(vacancy.getCostGratuityPercentUsed()).isEqualByComparingTo("4.81");
        // wage=600.00, bonus=round(600x8.33%)=49.98, el=0.00; PF base is ceiling-capped (600x26=15600 >
        // 15000.00) to 15000/26=576.9230769231 -> employerPf=round(x13%)=75.00; employerEsi=round(600x3.25%)
        // =19.50; gratuity=round(600x4.81%)=28.86 -> subtotal=600+49.98+0+75.00+19.50+28.86=773.34.
        assertThat(vacancy.getCostBeforeFeePerWorkerSnapshot()).isEqualByComparingTo("773.34");
        assertThat(view.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.costBeforeFeePerWorkerSnapshot()).isEqualByComparingTo("773.34");
        assertThat(view.warnings()).isEmpty();
        verify(statusHistory).save(any());
    }

    // ---- costPreview(): live for DRAFT, stamped-percentage-based for PUBLISHED, always headcount-live ---

    @Test
    void costPreview_draftVacancy_resolvesFreshRatesAndDesignationFlags() {
        Vacancy vacancy = draftVacancy(); // DAILY, payRate 600.00, bonus 8.33, headcountRequired 5
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId));
        stubMonthDaysAndHours();
        stubAllPayrollRatesPresent();

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.headcountRequired()).isEqualTo(5);
        assertThat(preview.perWorkerSubtotal()).isEqualByComparingTo("773.34"); // same arithmetic as the publish happy-path test
        assertThat(preview.grandTotal()).isEqualByComparingTo("3866.70"); // 773.34 x 5
    }

    @Test
    void costPreview_publishedVacancy_reusesStampedPercentages_notTodaysDesignationFlags() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy); // stamps pf=13.00, esi=3.25, gratuity=4.81 (see publishFixture)
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        stubMonthDaysAndHours();
        stubPayrollRate(LegacyStatutoryRate.PF_WAGE_CEILING, "15000.00");
        // Deliberately do NOT stub designationLookup.get at all - if costPreview tried to re-resolve the
        // designation for a PUBLISHED vacancy, this test would fail with a NullPointerException/unstubbed
        // call, proving the stamped percentages are reused verbatim instead.

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.perWorkerSubtotal()).isEqualByComparingTo("773.34");
        verify(designationLookup, never()).get(any());
    }

    @Test
    void costPreview_grandTotal_multipliesPerWorkerSubtotalByCurrentHeadcountRequired() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        ReflectionTestUtils.setField(vacancy, "headcountRequired", 10); // increased since publish, directional-only field
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        stubMonthDaysAndHours();
        stubPayrollRate(LegacyStatutoryRate.PF_WAGE_CEILING, "15000.00");

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.headcountRequired()).isEqualTo(10);
        assertThat(preview.grandTotal()).isEqualByComparingTo("7733.40"); // 773.34 x 10
    }

    @Test
    void costPreview_unknownVacancy_throwsResourceNotFound() {
        when(vacancies.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().costPreview(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- delete(): hard delete, DRAFT only -------------------------------------------------------------

    @Test
    void delete_whileDraft_isAllowed() {
        Vacancy vacancy = draftVacancy();
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.of(vacancy));

        assertThatCode(() -> service().delete(UUID.randomUUID())).doesNotThrowAnyException();
        verify(vacancies).delete(vacancy);
    }

    @Test
    void delete_oncePublished_throwsBusinessRule_mentionsCancellationNotDeletion() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.of(vacancy));

        assertThatThrownBy(() -> service().delete(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cancelled");
        // any(Vacancy.class), not bare any(): VacancyRepository extends both CrudRepository (delete(T))
        // and JpaSpecificationExecutor (delete(DeleteSpecification<T>)) - an untyped any() can't tell
        // Mockito which overload to stub/verify and fails to compile ("reference to delete is ambiguous").
        verify(vacancies, never()).delete(any(Vacancy.class));
    }

    @Test
    void delete_unknownVacancy_throwsResourceNotFound() {
        when(vacancies.findByIdForUpdate(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().delete(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- list(): batch company/designation name resolution --------------------------------------------

    private VacancySearchCriteria noFilters() {
        return new VacancySearchCriteria(null, null, null, null, null);
    }

    private void stubVacancyPage(Vacancy vacancy) {
        // Specifications.allOf(List.of()) returns null (no filters), so the first arg must be matched
        // with nullable(), not any() - an untyped/typed any() alone does not match an actual null here.
        Page<Vacancy> page = new PageImpl<>(List.of(vacancy), PageRequest.of(0, 20), 1);
        when(vacancies.findAll(nullable(Specification.class), any(Pageable.class))).thenReturn(page);
    }

    @Test
    void list_resolvesCompanyAndDesignationNames_happyPath() {
        stubVacancyPage(draftVacancy());
        stubNamesHappyPath();

        var result = service().list(noFilters(), PageRequest.of(0, 20));

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).companyName()).isEqualTo("Acme Builders");
        assertThat(result.content().get(0).designationName()).isEqualTo("Helper");
    }

    @Test
    void list_companyNoLongerResolvable_fallsBackToGenericLabel_doesNotFailThePage() {
        // Reproduces a real crash: a company soft-deleted after a vacancy was created against it used to
        // 500 the whole page with UnexpectedRollbackException, not just this one row - see
        // VacancyService.resolveCompanyNames's Javadoc for the full mechanism.
        stubVacancyPage(draftVacancy());
        when(companyLookup.getExisting(any())).thenReturn(Map.of());
        when(designationLookup.getExisting(any())).thenReturn(Map.of(designationId, new DesignationSummary(designationId, "Helper", skillCategoryId)));

        var result = service().list(noFilters(), PageRequest.of(0, 20));

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).companyName()).isEqualTo("Unknown company");
    }

    @Test
    void list_designationNoLongerResolvable_fallsBackToGenericLabel_doesNotFailThePage() {
        stubVacancyPage(draftVacancy());
        when(companyLookup.getExisting(any())).thenReturn(Map.of(companyId, new CompanySummary(companyId, "CMP0000001", "Acme Builders", UUID.randomUUID())));
        when(designationLookup.getExisting(any())).thenReturn(Map.of());

        var result = service().list(noFilters(), PageRequest.of(0, 20));

        assertThat(result.content()).hasSize(1);
        assertThat(result.content().get(0).designationName()).isEqualTo("Unknown designation");
    }
}
