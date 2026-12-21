package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.payroll.application.lookup.NightShiftWindow;
import in.anytimework.atwbackend.payroll.application.lookup.PayrollSettingLookup;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayFacts;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayQuote;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayTermsService;
import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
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
import in.anytimework.atwbackend.vacancy.domain.VacancyPayChoice;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatusHistoryRepository;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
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
import java.time.DayOfWeek;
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
import static org.mockito.Mockito.inOrder;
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
 * {@link Vacancy}'s class Javadoc), {@link VacancyService#publish}'s fail-closed chain (DRAFT, night transport,
 * payroll's pay-terms lock, the gross-pay cap) and {@link VacancyService#costPreview}. Since payroll redesign step 1e
 * the pay checks themselves are payroll's ({@code VacancyPayTermsService}, mocked here; its own tests cover them):
 * these tests prove the vacancy hands payroll the right facts and reacts to its answers.
 */
class VacancyServiceTest {

    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final VacancyStatusHistoryRepository statusHistory = mock(VacancyStatusHistoryRepository.class);
    private final VacancyApplicationRepository applications = mock(VacancyApplicationRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final DesignationLookupService designationLookup = mock(DesignationLookupService.class);
    private final PayrollSettingLookup payrollSettingLookup = mock(PayrollSettingLookup.class);
    private final VacancyPayTermsService payTerms = mock(VacancyPayTermsService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEndingService = mock(VacancyAssignmentEndingService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID companyId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID skillCategoryId = UUID.randomUUID();

    private VacancyService service() {
        return new VacancyService(vacancies, statusHistory, applications, companyLookup, designationLookup,
                payrollSettingLookup, payTerms, adminActorLookup, assignmentLookup, assignmentEndingService, currentAdmin,
                clock);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    /** A DRAFT vacancy: DAILY, payRate 600.00, no pay picks (every Pay Structure default), a plain day shift. */
    private Vacancy draftVacancy() {
        return new Vacancy("VAC0000001", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy salaryVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000002", companyId, companyAddressId, designationId, VacancyType.SALARY,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.MONTHLY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy hourlyVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000007", companyId, companyAddressId, designationId, VacancyType.HOURLY,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy pieceRateVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000008", companyId, companyAddressId, designationId, VacancyType.PIECE_RATE,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy nightShiftVacancy(boolean transportSafetyConfirmed) {
        return new Vacancy("VAC0000003", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(22, 0), LocalTime.of(6, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.WEEKLY, List.of(),
                transportSafetyConfirmed, null, null, false, true, null);
    }

    /** Like {@link #draftVacancy()} but with TWO week-off days, so a reorder-only update has something non-trivial to reorder. */
    private Vacancy draftVacancyWithTwoWeekOffDays() {
        return new Vacancy("VAC0000005", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY", "SATURDAY"}, false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);
    }

    private void publishFixture(Vacancy vacancy) {
        vacancy.publish(clock.instant());
    }

    private static final UUID BONUS_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID OVERTIME_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    /** A DRAFT vacancy with two pay picks: Bonus 10% and Overtime Pay 2× starting after 1 h. */
    private Vacancy vacancyWithPicks() {
        Vacancy vacancy = draftVacancy();
        vacancy.updatePayTerms(true, vacancy.getPayoutFrequency(), List.of(
                new VacancyPayChoice(BONUS_ID, new BigDecimal("10"), null),
                new VacancyPayChoice(OVERTIME_ID, new BigDecimal("2"), 1)));
        return vacancy;
    }

    private static List<VacancyPayValue> payValuesOf(Vacancy v) {
        return v.getPayValues().stream()
                .map(c -> new VacancyPayValue(c.getPayComponentId(), c.getValue(), c.getStartsAfterHours())).toList();
    }

    /** A payroll quote with only what the vacancy reads filled in: gross pay per day, warnings and the grand total. */
    private static VacancyPayQuote quote(BigDecimal grossPayPerDay, List<String> warnings, BigDecimal grandTotal) {
        VacancyPayQuote.Totals totals = new VacancyPayQuote.Totals(null, null, null, null, null, null, null, null, null,
                null, null, grandTotal);
        return new VacancyPayQuote(UUID.randomUUID(), 1, LocalDate.of(2026, 11, 27), "One day", new BigDecimal("600.00"),
                new BigDecimal("7.5"), false, new BigDecimal("500.00"), null, grossPayPerDay, List.of(), List.of(), totals,
                null, List.of(), List.of(), List.of(), warnings, List.of(), List.of(), null);
    }

    private void stubLock(VacancyPayQuote quote) {
        when(payTerms.lockAtPublish(any(), any(), any())).thenReturn(quote);
    }

    private void stubCap(String cap) {
        when(designationLookup.get(designationId)).thenReturn(new DesignationSummary(designationId, "Helper", skillCategoryId,
                cap == null ? null : new BigDecimal(cap)));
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

    private void stubSetting(PayrollSettingKey key, String value) {
        when(payrollSettingLookup.getNumber(eq(key), any())).thenReturn(new BigDecimal(value));
    }

    /** The night shift window's starting value (V70): every publish reads it once its earlier checks pass. */
    @BeforeEach
    void stubNightShiftWindow() {
        when(payrollSettingLookup.getNightShiftWindow(any()))
                .thenReturn(new NightShiftWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)));
    }

    /** A full-replace update command that matches every one of {@code v}'s current persisted values exactly - applying it is always a no-op. */
    private UpdateVacancyCommand updateCommandFrom(Vacancy v) {
        return new UpdateVacancyCommand(
                v.getDesignationId(), v.getCompanyAddressId(), v.getVacancyType(),
                v.getShiftStartTime(), v.getShiftEndTime(), v.getLunchDurationMinutes(),
                v.isLunchPaid(), v.isFoodProvided(), List.of(v.getWeekOffDays()),
                v.isOvertimeAllowed(),
                v.getPayoutFrequency(), payValuesOf(v), v.isTransportSafetyConfirmed(),
                v.getStartDate(), v.getTrialPeriodDays(), v.getTrialPeriodHours(), v.isTrialPeriodPaid(),
                v.isAutoRefillEnabled(), v.getMinimumRating(),
                v.getPayRate(), v.getHeadcountRequired(), v.getEndDate());
    }

    private UpdateVacancyCommand withVacancyType(Vacancy v, VacancyType type) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), type, b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withStartDate(Vacancy v, LocalDate startDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), startDate,
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withPayRate(Vacancy v, BigDecimal payRate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), payRate, b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withHeadcountRequired(Vacancy v, int headcountRequired) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), headcountRequired, b.endDate());
    }

    private UpdateVacancyCommand withEndDate(Vacancy v, LocalDate endDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), endDate);
    }

    private UpdateVacancyCommand withLunchPaid(Vacancy v, boolean lunchPaid) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), lunchPaid, b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withWeekOffDays(Vacancy v, List<String> weekOffDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), weekOffDays,
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withPayValues(Vacancy v, List<VacancyPayValue> payValues) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payoutFrequency(), payValues, b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodDays(Vacancy v, Integer trialPeriodDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                trialPeriodDays, b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodHours(Vacancy v, Integer trialPeriodHours) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), trialPeriodHours, b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withMinimumRating(Vacancy v, BigDecimal minimumRating) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                minimumRating, b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withAutoRefillEnabled(Vacancy v, boolean autoRefillEnabled) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(),
                b.payoutFrequency(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), autoRefillEnabled,
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private CreateVacancyCommand createCommand() {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);
    }

    /** Like {@link #createCommand()} but with a caller-chosen {@code vacancyType}/{@code trialPeriodDays}/{@code trialPeriodHours} - needed for {@code validateTrialPeriodCaps} tests. */
    private CreateVacancyCommand createCommand(VacancyType vacancyType, Integer trialPeriodDays, Integer trialPeriodHours) {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, vacancyType,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, PayoutFrequency.WEEKLY, List.of(),
                false, trialPeriodDays, trialPeriodHours, false, true, null);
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
                List.of("FUNDAY"), false, PayoutFrequency.WEEKLY, List.of(),
                false, null, null, false, true, null);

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
        verify(payTerms).checkPayValues(PayStructureType.DAILY, List.of());
    }

    @Test
    void create_payValuesRefusedByPayroll_throws_andSavesNothing() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Statutory Bonus must be between 8.33% and 20%."))
                .when(payTerms).checkPayValues(any(), any());

        assertThatThrownBy(() -> service().create(createCommand()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Statutory Bonus");
        verify(vacancies, never()).save(any());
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
    // payValues: compared as a set, scale-invariant, and checked by payroll only while DRAFT) -------------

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
    void update_tier1Field_payValues_whileDraft_isFreelyEditable_andCheckedByPayroll() {
        Vacancy vacancy = draftVacancy(); // no picks
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        List<VacancyPayValue> picks = List.of(new VacancyPayValue(BONUS_ID, new BigDecimal("12"), null));

        assertThatCode(() -> service().update(UUID.randomUUID(), withPayValues(vacancy, picks)))
                .doesNotThrowAnyException();
        assertThat(payValuesOf(vacancy)).containsExactlyElementsOf(picks);
        verify(payTerms).checkPayValues(PayStructureType.DAILY, picks);
    }

    @Test
    void update_tier1Field_payValues_whileDraft_refusedByPayroll_changesNothing() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Statutory Bonus must be between 8.33% and 20%."))
                .when(payTerms).checkPayValues(any(), any());

        assertThatThrownBy(() -> service().update(UUID.randomUUID(),
                withPayValues(vacancy, List.of(new VacancyPayValue(BONUS_ID, new BigDecimal("50"), null)))))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(vacancy.getPayValues()).isEmpty();
    }

    @Test
    void update_tier1Field_payValues_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = vacancyWithPicks(); // Bonus 10, Overtime 2× after 1 h
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withPayValues(vacancy, List.of(
                new VacancyPayValue(BONUS_ID, new BigDecimal("12"), null),
                new VacancyPayValue(OVERTIME_ID, new BigDecimal("2"), 1)))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payValues");
        verify(payTerms, never()).checkPayValues(any(), any());
    }

    @Test
    void update_tier1Field_payValues_oncePublished_sameValuesReorderedAndRescaled_isNoOpNotAnError() {
        // Same two picks, opposite order, "10.0000" for 10 - compared as a set, scale-invariant (VacancyPayChoice
        // equality), so this must succeed; payroll is not asked again once published.
        Vacancy vacancy = vacancyWithPicks();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withPayValues(vacancy, List.of(
                new VacancyPayValue(OVERTIME_ID, new BigDecimal("2.00"), 1),
                new VacancyPayValue(BONUS_ID, new BigDecimal("10.0000"), null)))))
                .doesNotThrowAnyException();
        verify(payTerms, never()).checkPayValues(any(), any());
    }

    @Test
    void update_tier1Field_payValues_oncePublished_droppingAPick_isRejected() {
        Vacancy vacancy = vacancyWithPicks();
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withPayValues(vacancy, List.of(
                new VacancyPayValue(BONUS_ID, new BigDecimal("10"), null)))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("payValues");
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
                Set.of(), new BigDecimal("600.00"), false, PayoutFrequency.WEEKLY, null, null,
                false, true, otherEnd, null, null, otherStart, null, null, 30, true);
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
                VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(17, 0), Set.of(), new BigDecimal("600.00"),
                false, PayoutFrequency.WEEKLY, null, null, false, true, originalEnd.plusDays(20), null, null,
                originalEnd.plusDays(3), originalEnd.plusDays(5).atStartOfDay(clock.getZone()).toInstant(),
                AssignmentEndedReason.COMPANY_REMOVAL, 30, true);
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

    // ---- update(): an end date moved later reopens payroll on the running assignments (payroll redesign step 1f).
    // The payroll sweep stops visiting an assignment once its payroll is settled; the added days must still be paid. --

    @Test
    void update_endDateMovedLater_clearsPayrollSettledOnTheVacancysRunningAssignments_inOneUpdate() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        UUID vacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(vacancyId, withEndDate(vacancy, vacancy.getEndDate().plusDays(10)));

        verify(applications, times(1)).clearPayrollSettledOfRunningAssignments(
                vacancyId, VacancyApplicationStatus.ACCEPTED, clock.instant());
    }

    @Test
    void update_endDateMovedLater_clearsPayrollSettledOnlyAfterEndingTheConflictingWorkers() {
        // A worker ended for EXTENSION_CONFLICT keeps his old end date, so his payroll must stay settled: the clear
        // runs after his ending (the repository flushes it first) and only touches assignments that haven't ended.
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate originalEnd = vacancy.getEndDate();
        UUID vacancyId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        UUID otherApplicationId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerId)));
        when(assignmentLookup.applicationIdsForWorker(workerId)).thenReturn(List.of(otherApplicationId));
        when(assignmentLookup.getAll(List.of(otherApplicationId))).thenReturn(Map.of(otherApplicationId,
                otherActiveAssignment(UUID.randomUUID(), workerId, originalEnd.plusDays(3), originalEnd.plusDays(20))));

        service().update(vacancyId, withEndDate(vacancy, originalEnd.plusDays(10)));

        InOrder order = inOrder(assignmentEndingService, applications);
        order.verify(assignmentEndingService).endAssignment(vacancyId, workerId, AssignmentEndedReason.EXTENSION_CONFLICT);
        order.verify(applications).clearPayrollSettledOfRunningAssignments(
                vacancyId, VacancyApplicationStatus.ACCEPTED, clock.instant());
    }

    @Test
    void update_endDateUnchanged_neverClearsPayrollSettled() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(UUID.randomUUID(), updateCommandFrom(vacancy));

        verify(applications, never()).clearPayrollSettledOfRunningAssignments(any(), any(), any());
    }

    @Test
    void update_endDateMovedEarlierWhileDraft_neverClearsPayrollSettled() {
        // Only a LATER end date adds days to pay; an earlier one (allowed while DRAFT) reopens nothing.
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        LocalDate earlier = vacancy.getEndDate().minusDays(5);

        service().update(UUID.randomUUID(), withEndDate(vacancy, earlier));

        assertThat(vacancy.getEndDate()).isEqualTo(earlier);
        verify(applications, never()).clearPayrollSettledOfRunningAssignments(any(), any(), any());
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

    // ---- publish(): payroll checks and locks the pay terms (VacancyPayTermsService.lockAtPublish) --------

    @Test
    void publish_handsPayrollTheVacancyFacts_andTheAdmin() {
        Vacancy vacancy = vacancyWithPicks(); // DAILY 600.00, 09:00-17:00, 30 min paid lunch, Sunday off, overtime on
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quote(new BigDecimal("650"), List.of(), new BigDecimal("900")));
        UUID adminId = UUID.randomUUID();
        when(currentAdmin.id()).thenReturn(Optional.of(adminId));

        service().publish(UUID.randomUUID());

        ArgumentCaptor<VacancyPayFacts> facts = ArgumentCaptor.forClass(VacancyPayFacts.class);
        verify(payTerms).lockAtPublish(eq(vacancy.getId()), facts.capture(), eq(adminId));
        VacancyPayFacts f = facts.getValue();
        assertThat(f.vacancyType()).isEqualTo(PayStructureType.DAILY);
        assertThat(f.companyId()).isEqualTo(companyId);
        assertThat(f.companyAddressId()).isEqualTo(companyAddressId);
        assertThat(f.designationId()).isEqualTo(designationId);
        assertThat(f.payRate()).isEqualByComparingTo("600.00");
        assertThat(f.shiftStartTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(f.shiftEndTime()).isEqualTo(LocalTime.of(17, 0));
        assertThat(f.lunchDurationMinutes()).isEqualTo(30);
        assertThat(f.lunchPaid()).isTrue();
        assertThat(f.weekOffDays()).containsExactly(DayOfWeek.SUNDAY);
        assertThat(f.overtimeAllowed()).isTrue();
        assertThat(f.payValues()).containsExactlyInAnyOrder(
                new VacancyPayValue(BONUS_ID, new BigDecimal("10"), null),
                new VacancyPayValue(OVERTIME_ID, new BigDecimal("2"), 1));
    }

    @Test
    void publish_payrollRefuses_propagates_andNeverStampsOrWritesHistory() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        when(payTerms.lockAtPublish(any(), any(), any())).thenThrow(new BusinessRuleException(
                "The pay rate after the Benefits inside it is ₹62.50 an hour, below minimum wage ₹70.00 an hour (§6.3)."));

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("minimum wage");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
        assertThat(vacancy.getPublishedAt()).isNull();
        verify(statusHistory, never()).save(any());
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_payrollWarnings_comeBackOnTheResponse() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quote(new BigDecimal("650"), List.of("Overtime Pay 1.5× is below the legal minimum 2× (§2.5)."),
                new BigDecimal("900")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.warnings()).containsExactly("Overtime Pay 1.5× is below the legal minimum 2× (§2.5).");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    // ---- publish(): gross-pay cap (SALARY/DAILY only: payroll gives grossPayPerDay only for those) - WARN
    // surfaces a warning and still publishes; BLOCK rejects; no gross pay per day never reads the cap -----

    @Test
    void publish_grossPayExceedsCap_warnEnforcement_publishesWithWarning() {
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap("700.00");
        stubLock(quote(new BigDecimal("769.230769"), List.of(), new BigDecimal("25000")));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any())).thenReturn("WARN");

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).hasSize(1);
        assertThat(view.warnings().get(0)).contains("769.23").contains("gross pay cap").contains("per day");
    }

    @Test
    void publish_grossPayExceedsCap_blockEnforcement_rejectsPublish() {
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubCap("700.00");
        stubLock(quote(new BigDecimal("769.230769"), List.of(), new BigDecimal("25000")));
        when(payrollSettingLookup.getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any())).thenReturn("BLOCK");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("gross pay cap")
                .hasMessageContaining("per day");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
        verify(vacancies, never()).save(any());
    }

    @Test
    void publish_grossPayWithinCap_enforcementSettingNeverResolved() {
        Vacancy vacancy = salaryVacancy(new BigDecimal("20000.00"));
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap("2000.00");
        stubLock(quote(new BigDecimal("769.230769"), List.of(), new BigDecimal("25000")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(view.warnings()).isEmpty();
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any());
    }

    @Test
    void publish_noGrossPayPerDay_hourlyOrPieceRate_neverReadsTheCap() {
        Vacancy vacancy = hourlyVacancy(new BigDecimal("100000.00"));
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubLock(quote(null, List.of(), new BigDecimal("900000")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).isEmpty();
        verify(designationLookup, never()).get(any());
        verify(payrollSettingLookup, never()).getChoice(eq(PayrollSettingKey.GROSS_PAY_CAP_ENFORCEMENT), any());
    }

    // ---- publish(): night-shift / transport-safety gate (checked BEFORE payroll is asked) ------------

    @Test
    void publish_nightShiftWithoutTransportSafetyConfirmed_throwsBusinessRule_beforePayrollIsAsked() {
        Vacancy vacancy = nightShiftVacancy(false);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("night-shift");
        verify(payTerms, never()).lockAtPublish(any(), any(), any());
    }

    @Test
    void publish_nightShiftWithTransportSafetyConfirmed_succeeds() {
        Vacancy vacancy = nightShiftVacancy(true);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quote(new BigDecimal("650"), List.of(), new BigDecimal("900")));

        assertThatCode(() -> service().publish(UUID.randomUUID())).doesNotThrowAnyException();
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    // ---- publish(): happy path - stamping + status history -------------------------------------------

    @Test
    void publish_happyPath_stampsPublishedAtAndWritesStatusHistory() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quote(new BigDecimal("650"), List.of(), new BigDecimal("900")));

        VacancyView view = service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(vacancy.getPublishedAt()).isEqualTo(clock.instant());
        assertThat(view.status()).isEqualTo(VacancyStatus.PUBLISHED);
        assertThat(view.warnings()).isEmpty();
        verify(statusHistory).save(any());
    }

    // ---- costPreview(): payroll's quote - today's version for DRAFT, the locked one once published ------

    @Test
    void costPreview_draftVacancy_usesPayrollsPreview() {
        Vacancy vacancy = vacancyWithPicks(); // headcountRequired 5
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        when(payTerms.preview(any())).thenReturn(quote(null, List.of(), new BigDecimal("773.34")));

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.locked()).isFalse();
        assertThat(preview.headcountRequired()).isEqualTo(5);
        assertThat(preview.totalForHeadcount()).isEqualByComparingTo("3866.70"); // 773.34 x 5
        ArgumentCaptor<VacancyPayFacts> facts = ArgumentCaptor.forClass(VacancyPayFacts.class);
        verify(payTerms).preview(facts.capture());
        assertThat(facts.getValue().payValues()).hasSize(2);
        verify(payTerms, never()).previewLocked(any(), any());
    }

    @Test
    void costPreview_publishedVacancy_usesTheLockedTerms() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        when(payTerms.previewLocked(any(), any())).thenReturn(quote(null, List.of(), new BigDecimal("773.34")));

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.locked()).isTrue();
        verify(payTerms).previewLocked(eq(vacancy.getId()), any());
        verify(payTerms, never()).preview(any());
    }

    @Test
    void costPreview_total_multipliesTheGrandTotalByCurrentHeadcountRequired() {
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        ReflectionTestUtils.setField(vacancy, "headcountRequired", 10); // increased since publish, directional-only field
        when(vacancies.findById(any())).thenReturn(Optional.of(vacancy));
        when(payTerms.previewLocked(any(), any())).thenReturn(quote(null, List.of(), new BigDecimal("773.34")));

        VacancyCostPreviewView preview = service().costPreview(UUID.randomUUID());

        assertThat(preview.headcountRequired()).isEqualTo(10);
        assertThat(preview.totalForHeadcount()).isEqualByComparingTo("7733.40"); // 773.34 x 10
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
