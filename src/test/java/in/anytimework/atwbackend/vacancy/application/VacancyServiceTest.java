package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanySummary;
import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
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
import org.springframework.context.ApplicationEventPublisher;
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
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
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
 * payroll's pay-terms lock, the trial's cap and fit, the gross-pay cap) and {@link VacancyService#costPreview}. Since payroll redesign step 1e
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
    private final VacancyTypeRuleService typeRules = mock(VacancyTypeRuleService.class);
    private final AdminActorLookupService adminActorLookup = mock(AdminActorLookupService.class);
    private final VacancyAssignmentLookupService assignmentLookup = mock(VacancyAssignmentLookupService.class);
    private final VacancyAssignmentEndingService assignmentEndingService = mock(VacancyAssignmentEndingService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T06:00:00Z"), ZoneOffset.UTC);

    private final UUID companyId = UUID.randomUUID();
    private final UUID companyAddressId = UUID.randomUUID();
    private final UUID designationId = UUID.randomUUID();
    private final UUID skillCategoryId = UUID.randomUUID();

    private VacancyService service() {
        return service(clock);
    }

    /** The service with its clock at {@code at}: for the tests that depend on the time of day. */
    private VacancyService service(Clock at) {
        return new VacancyService(vacancies, statusHistory, applications, companyLookup, designationLookup,
                payrollSettingLookup, payTerms, typeRules, adminActorLookup,
                new WorkerBookings(applications, vacancies, assignmentLookup, at),
                new VacancyWorkingDays(mock(FestivalLookup.class)), assignmentEndingService,
                currentAdmin, events, at);
    }

    // ---- fixtures ---------------------------------------------------------------------------------

    /** A DRAFT vacancy: DAILY, payRate 600.00, no pay picks (every Pay Structure default), a plain day shift. */
    private Vacancy draftVacancy() {
        return new Vacancy("VAC0000001", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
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
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy pieceRateVacancy(BigDecimal payRate) {
        return new Vacancy("VAC0000008", companyId, companyAddressId, designationId, VacancyType.PIECE_RATE,
                5, payRate, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                false, null, null, false, true, null);
    }

    private Vacancy nightShiftVacancy(boolean transportSafetyConfirmed) {
        return new Vacancy("VAC0000003", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(22, 0), LocalTime.of(6, 0), 30, true, false,
                new String[]{"SUNDAY"}, false, PayoutFrequency.DAILY, List.of(),
                transportSafetyConfirmed, null, null, false, true, null);
    }

    /** Like {@link #draftVacancy()} but with TWO week-off days, so a reorder-only update has something non-trivial to reorder. */
    private Vacancy draftVacancyWithTwoWeekOffDays() {
        return new Vacancy("VAC0000005", companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                new String[]{"SUNDAY", "SATURDAY"}, false, PayoutFrequency.DAILY, List.of(),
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

    /** Like {@link #quote} with the shift's paid hours payroll reports ({@code null} for Salary). */
    private static VacancyPayQuote quoteWithPayableHours(String payableHours) {
        VacancyPayQuote q = quote(new BigDecimal("650"), List.of(), new BigDecimal("900"));
        return new VacancyPayQuote(q.payStructureVersionId(), q.versionNo(), q.asOf(), q.quotedFor(), q.payRate(),
                payableHours == null ? null : new BigDecimal(payableHours), q.nightShift(), q.minimumDailyWage(),
                q.minimumWage(), q.grossPayPerDay(), q.lines(), q.statutoryRows(), q.totals(), q.overtime(),
                q.paidPerEvent(), q.valuesUsed(), q.blocks(), q.warnings(), q.notes(), q.statutoryVersions(),
                q.assumptions());
    }

    /** {@code vacancy} cut to the dates {@code from}..{@code to} with a trial, for the publish trial-fit tests. */
    private static Vacancy withDatesAndTrial(Vacancy vacancy, LocalDate from, LocalDate to, Integer days, Integer hours) {
        vacancy.updateEngagementTerms(from, vacancy.isAutoRefillEnabled(), vacancy.getMinimumRating());
        vacancy.updateEndDate(to);
        vacancy.updateTrial(days, hours, false);
        return vacancy;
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

    /** The seeded type rules (V76): Salary is paid monthly, every other type daily. */
    @BeforeEach
    void stubTypeRules() {
        when(typeRules.payoutFrequency(any())).thenAnswer(inv -> inv.getArgument(0) == VacancyType.SALARY
                ? PayoutFrequency.MONTHLY : PayoutFrequency.DAILY);
    }

    /** A full-replace update command that matches every one of {@code v}'s current persisted values exactly - applying it is always a no-op. */
    private UpdateVacancyCommand updateCommandFrom(Vacancy v) {
        return new UpdateVacancyCommand(
                v.getDesignationId(), v.getCompanyAddressId(), v.getVacancyType(),
                v.getShiftStartTime(), v.getShiftEndTime(), v.getLunchDurationMinutes(),
                v.isLunchPaid(), v.isFoodProvided(), List.of(v.getWeekOffDays()),
                v.isOvertimeAllowed(), payValuesOf(v), v.isTransportSafetyConfirmed(),
                v.getStartDate(), v.getTrialPeriodDays(), v.getTrialPeriodHours(), v.isTrialPeriodPaid(),
                v.isAutoRefillEnabled(), v.getMinimumRating(),
                v.getPayRate(), v.getHeadcountRequired(), v.getEndDate());
    }

    private UpdateVacancyCommand withVacancyType(Vacancy v, VacancyType type) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), type, b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withStartDate(Vacancy v, LocalDate startDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), startDate,
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withPayRate(Vacancy v, BigDecimal payRate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), payRate, b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withHeadcountRequired(Vacancy v, int headcountRequired) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), headcountRequired, b.endDate());
    }

    private UpdateVacancyCommand withEndDate(Vacancy v, LocalDate endDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), endDate);
    }

    private UpdateVacancyCommand withLunchPaid(Vacancy v, boolean lunchPaid) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), lunchPaid, b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withWeekOffDays(Vacancy v, List<String> weekOffDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), weekOffDays,
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withPayValues(Vacancy v, List<VacancyPayValue> payValues) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), payValues, b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodDays(Vacancy v, Integer trialPeriodDays) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                trialPeriodDays, b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodHours(Vacancy v, Integer trialPeriodHours) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), trialPeriodHours, b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withTrialPeriodPaid(Vacancy v, boolean trialPeriodPaid) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), trialPeriodPaid, b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withDates(Vacancy v, LocalDate startDate, LocalDate endDate) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), startDate,
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), endDate);
    }

    private UpdateVacancyCommand withOvertimeAllowed(Vacancy v, boolean overtimeAllowed) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                overtimeAllowed, b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withMinimumRating(Vacancy v, BigDecimal minimumRating) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), b.autoRefillEnabled(),
                minimumRating, b.payRate(), b.headcountRequired(), b.endDate());
    }

    private UpdateVacancyCommand withAutoRefillEnabled(Vacancy v, boolean autoRefillEnabled) {
        UpdateVacancyCommand b = updateCommandFrom(v);
        return new UpdateVacancyCommand(b.designationId(), b.companyAddressId(), b.vacancyType(), b.shiftStartTime(),
                b.shiftEndTime(), b.lunchDurationMinutes(), b.lunchPaid(), b.foodProvided(), b.weekOffDays(),
                b.overtimeAllowed(), b.payValues(), b.transportSafetyConfirmed(), b.startDate(),
                b.trialPeriodDays(), b.trialPeriodHours(), b.trialPeriodPaid(), autoRefillEnabled,
                b.minimumRating(), b.payRate(), b.headcountRequired(), b.endDate());
    }

    private CreateVacancyCommand createCommand() {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, VacancyType.DAILY,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, List.of(),
                false, null, null, false, true, null);
    }

    /** Like {@link #createCommand()} but with a caller-chosen {@code vacancyType}/{@code trialPeriodDays}/{@code trialPeriodHours} - needed for {@code validateTrialPeriodCaps} tests. */
    private CreateVacancyCommand createCommand(VacancyType vacancyType, Integer trialPeriodDays, Integer trialPeriodHours) {
        return new CreateVacancyCommand(companyId, companyAddressId, designationId, vacancyType,
                5, new BigDecimal("600.00"), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), false, List.of(),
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
                List.of("FUNDAY"), false, List.of(),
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
        verify(payTerms).checkDraftPayTerms(PayStructureType.DAILY, List.of(), false);
    }

    @Test
    void create_payValuesRefusedByPayroll_throws_andSavesNothing() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Statutory Bonus must be between 8.33% and 20%."))
                .when(payTerms).checkDraftPayTerms(any(), any(), anyBoolean());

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
    void create_salaryVacancy_withTrialPeriodHours_isRefused_aSalaryTrialIsInDays() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);

        assertThatThrownBy(() -> service().create(createCommand(VacancyType.SALARY, null, 4)))
                .isInstanceOf(ValidationException.class)
                .hasMessage("'trialPeriodHours' is not used by a SALARY vacancy: its trial is set in days "
                        + "(trialPeriodDays). Leave trialPeriodHours empty.");
        verify(vacancies, never()).save(any());
    }

    @Test
    void create_nonSalaryVacancy_withTrialPeriodDays_isRefused_theirTrialIsInHours() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);

        for (VacancyType type : List.of(VacancyType.DAILY, VacancyType.HOURLY, VacancyType.PIECE_RATE)) {
            assertThatThrownBy(() -> service().create(createCommand(type, 1, null)))
                    .isInstanceOf(ValidationException.class)
                    .hasMessage("'trialPeriodDays' is only for a SALARY vacancy: a " + type + " vacancy's trial is set "
                            + "in hours (trialPeriodHours). Leave trialPeriodDays empty.");
        }
        verify(vacancies, never()).save(any());
    }

    // ---- create(): the payout frequency comes from the type's rule (plan §18 AJ-2) --------------------

    @Test
    void create_setsThePayoutFrequencyFromTheTypeRule() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        when(vacancies.nextVacancyCodeSequenceValue()).thenReturn(1L, 2L);
        when(vacancies.save(any())).thenAnswer(inv -> inv.getArgument(0));
        stubNamesHappyPath();

        VacancyView daily = service().create(createCommand());
        VacancyView salary = service().create(createCommand(VacancyType.SALARY, null, null));
        when(typeRules.payoutFrequency(VacancyType.DAILY)).thenReturn(PayoutFrequency.MONTHLY); // a later migration
        VacancyView dailyAfterTheRuleChanged = service().create(createCommand());

        assertThat(daily.payoutFrequency()).isEqualTo(PayoutFrequency.DAILY);
        assertThat(salary.payoutFrequency()).isEqualTo(PayoutFrequency.MONTHLY);
        assertThat(dailyAfterTheRuleChanged.payoutFrequency())
                .as("read from the rule each time, not a fixed Salary/other mapping")
                .isEqualTo(PayoutFrequency.MONTHLY);
    }

    // ---- create(): "overtime allowed" goes to payroll, which refuses it without an active Overtime Pay ---------

    @Test
    void create_overtimeAllowed_isHandedToPayroll_whichRefusesItWithoutAnActiveOvertimePay() {
        when(companyLookup.isActive(companyId)).thenReturn(true);
        when(companyLookup.addressBelongsToCompany(companyId, companyAddressId)).thenReturn(true);
        when(designationLookup.exists(designationId)).thenReturn(true);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Overtime can’t be allowed: the Piece Rate Pay Structure "
                + "in force has no active Overtime Pay. Turn overtime off."))
                .when(payTerms).checkDraftPayTerms(PayStructureType.PIECE_RATE, List.of(), true);
        CreateVacancyCommand pieceWithOvertime = new CreateVacancyCommand(companyId, companyAddressId, designationId,
                VacancyType.PIECE_RATE, 5, new BigDecimal("25.00"), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31), LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true, false,
                List.of("SUNDAY"), true, List.of(), false, null, null, false, true, null);

        assertThatThrownBy(() -> service().create(pieceWithOvertime))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("no active Overtime Pay");
        verify(vacancies, never()).save(any());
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
        verify(payTerms).checkDraftPayTerms(PayStructureType.DAILY, picks, false);
    }

    @Test
    void update_tier1Field_payValues_whileDraft_refusedByPayroll_changesNothing() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Statutory Bonus must be between 8.33% and 20%."))
                .when(payTerms).checkDraftPayTerms(any(), any(), anyBoolean());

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
        verify(payTerms, never()).checkDraftPayTerms(any(), any(), anyBoolean());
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
        verify(payTerms, never()).checkDraftPayTerms(any(), any(), anyBoolean());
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

    // ---- update(): the trial is Tier 1 since step 1g (spec §6.4, plan §18 AJ-6) and checked only while DRAFT --------

    @Test
    void update_tier1Field_trial_oncePublished_changedValue_isRejected_evenBeforeAnyWorkerJoins() {
        Vacancy vacancy = draftVacancy(); // DAILY, no trial, firstApplicantAt stays null
        publishFixture(vacancy);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodHours(vacancy, 4)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodHours' cannot be changed once a vacancy is published.");
        assertThat(vacancy.getTrialPeriodHours()).isNull();
    }

    @Test
    void update_tier1Field_trialPeriodDays_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = salaryVacancy(new BigDecimal("30000.00"));
        vacancy.updateTrial(2, null, false);
        publishFixture(vacancy); // firstApplicantAt stays null
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodDays(vacancy, 1)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodDays' cannot be changed once a vacancy is published.");
        assertThat(vacancy.getTrialPeriodDays()).isEqualTo(2);
    }

    @Test
    void update_tier1Field_trialPeriodPaid_oncePublished_changedValue_isRejected() {
        Vacancy vacancy = draftVacancy();
        vacancy.updateTrial(null, 4, false);
        publishFixture(vacancy); // firstApplicantAt stays null
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodPaid(vacancy, true)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodPaid' cannot be changed once a vacancy is published.");
        assertThat(vacancy.isTrialPeriodPaid()).isFalse();
    }

    @Test
    void update_tier1Field_trial_oncePublished_sameValue_isANoOp_andNotCheckedAgainstALoweredCap() {
        Vacancy vacancy = draftVacancy();
        vacancy.updateTrial(null, 4, false);
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        assertThatCode(() -> service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, 6)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getTrialPeriodHours()).isEqualTo(4);
        assertThat(vacancy.getHeadcountRequired()).isEqualTo(6);
        verify(payrollSettingLookup, never()).getNumber(eq(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER), any());
    }

    @Test
    void update_trial_whileDraft_pastTheCap_isRejected() {
        Vacancy vacancy = draftVacancy(); // DAILY, trialPeriodHours = null
        stubForUpdate(vacancy);
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodHours(vacancy, 5)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("trialPeriodHours");
        assertThat(vacancy.getTrialPeriodHours()).isNull();
    }

    @Test
    void update_trial_whileDraft_atCap_succeeds() {
        Vacancy vacancy = draftVacancy();
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0");

        assertThatCode(() -> service().update(UUID.randomUUID(), withTrialPeriodHours(vacancy, 4)))
                .doesNotThrowAnyException();
        assertThat(vacancy.getTrialPeriodHours()).isEqualTo(4);
    }

    @Test
    void update_trial_whileDraft_inTheWrongUnit_isRefused() {
        Vacancy vacancy = draftVacancy(); // DAILY: its trial is in hours
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withTrialPeriodDays(vacancy, 2)))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("'trialPeriodDays' is only for a SALARY vacancy");
        assertThat(vacancy.getTrialPeriodDays()).isNull();
    }

    // ---- update(): until the first worker joins, a published start date can move, but the trial must still fit ----

    @Test
    void update_oncePublished_movingTheStartDateLater_soTheSalaryTrialNoLongerFits_isRefused() {
        // Mon 4 to Fri 8 Jan 2027, published with a 2-day trial. Starting on Thu 7 leaves Thu and Fri, exactly the
        // trial, which can't be passed, and the trial itself can no longer shrink (Tier 1).
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2027, 1, 4),
                LocalDate.of(2027, 1, 8), 2, null);
        publishFixture(vacancy); // firstApplicantAt stays null, so the start date is still open
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2027, 1, 7))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (2 days) doesn't fit this vacancy: from 2027-01-07 to 2027-01-08 it has 2 "
                        + "working days (week-off and festival days not counted), and a worker passes a trial only by working longer "
                        + "than it. Choose an earlier start date or extend the end date (the trial can't change once "
                        + "published).");
        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 4));
        verify(vacancies, never()).save(any());
        verify(payTerms, never()).paidMinutesPerShift(any(), any(), anyInt(), anyBoolean()); // Salary counts days
    }

    @Test
    void update_oncePublished_movingTheStartDateLater_withTheEndDateExtendedInTheSameRequest_isAccepted() {
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2027, 1, 4),
                LocalDate.of(2027, 1, 8), 2, null);
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        // Thu 7 to Sat 9 Jan: 3 working days for a 2-day trial.
        service().update(UUID.randomUUID(), withDates(vacancy, LocalDate.of(2027, 1, 7), LocalDate.of(2027, 1, 9)));

        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 7));
        assertThat(vacancy.getEndDate()).isEqualTo(LocalDate.of(2027, 1, 9));
    }

    @Test
    void update_oncePublished_movingTheStartDateLater_soTheHourTrialNoLongerFits_isRefused_onPayrollsPaidMinutes() {
        // The 09:00-17:00 shift with a paid lunch is 8 paid hours (payroll's figure). An 8-hour trial fits on Mon 4 and
        // Tue 5 Jan 2027 (16 h); starting on Tue 5 leaves exactly 8 h.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 5), null, 8);
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        when(payTerms.paidMinutesPerShift(LocalTime.of(9, 0), LocalTime.of(17, 0), 30, true)).thenReturn(480L);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2027, 1, 5))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (8 hours) doesn't fit this vacancy: on 2027-01-05 it has 8 h of paid work (1 "
                        + "working day x 8 h), and a worker passes a trial only by working longer than it. Choose an "
                        + "earlier start date or extend the end date (the trial can't change once published).");
        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 4));
    }

    @Test
    void update_oncePublished_aStartDateMovedEarlier_orStillNotPastToday_isNotCheckedForTheTrial() {
        // Today is Fri 27 Nov 2026. From today this vacancy (8 paid hours a day, an 8-hour trial, ending today) has no
        // room left for its trial, but none of these moves takes away a day a worker could still work.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 27),
                null, 8);
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2026, 11, 25))); // still before today
        service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2026, 11, 27))); // today
        service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2026, 11, 18))); // earlier

        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2026, 11, 18));
        verify(payTerms, never()).paidMinutesPerShift(any(), any(), anyInt(), anyBoolean());
    }

    @Test
    void update_whileDraft_movingTheStartDateLater_isNotCheckedForTheTrial_soADaysTrialIsNotRefused() {
        // The same move refused above once published: in DRAFT the fit is publish's check, so moving the start to Thu 7
        // Jan 2027 (2 working days left for a 2-day trial) is saved.
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2027, 1, 4),
                LocalDate.of(2027, 1, 8), 2, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2027, 1, 7)));

        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 7));
    }

    @Test
    void update_whileDraft_movingTheStartDateLater_isNotCheckedForTheTrial_soPayrollsPaidMinutesAreNotAsked() {
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 5), null, 8);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "8");

        service().update(UUID.randomUUID(), withStartDate(vacancy, LocalDate.of(2027, 1, 5)));

        assertThat(vacancy.getStartDate()).isEqualTo(LocalDate.of(2027, 1, 5));
        verify(payTerms, never()).paidMinutesPerShift(any(), any(), anyInt(), anyBoolean());
    }

    // ---- update(): the payout frequency follows the type while DRAFT and is kept from publish on ----------

    @Test
    void update_whileDraft_changingTheType_movesThePayoutFrequencyWithIt() {
        Vacancy vacancy = draftVacancy(); // DAILY -> DAILY
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(UUID.randomUUID(), withVacancyType(vacancy, VacancyType.SALARY));

        assertThat(vacancy.getVacancyType()).isEqualTo(VacancyType.SALARY);
        assertThat(vacancy.getPayoutFrequency()).isEqualTo(PayoutFrequency.MONTHLY);
        verify(typeRules).payoutFrequency(VacancyType.SALARY); // the submitted type's rule, read from the table
    }

    @Test
    void update_oncePublished_keepsThePayoutFrequencyOfPublish_evenIfTheRuleChangedSince() {
        Vacancy vacancy = draftVacancy(); // DAILY -> DAILY
        publishFixture(vacancy);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(typeRules.payoutFrequency(VacancyType.DAILY)).thenReturn(PayoutFrequency.MONTHLY); // a later migration

        service().update(UUID.randomUUID(), withHeadcountRequired(vacancy, 6));

        assertThat(vacancy.getPayoutFrequency()).isEqualTo(PayoutFrequency.DAILY);
    }

    // ---- update(): "overtime allowed" is checked by payroll while DRAFT ---------------------------------------

    @Test
    void update_whileDraft_turningOvertimeOn_isCheckedByPayroll() {
        Vacancy vacancy = draftVacancy(); // DAILY, overtime off
        stubForUpdate(vacancy);
        stubNamesHappyPath();

        service().update(UUID.randomUUID(), withOvertimeAllowed(vacancy, true));

        verify(payTerms).checkDraftPayTerms(PayStructureType.DAILY, List.of(), true);
        assertThat(vacancy.isOvertimeAllowed()).isTrue();
    }

    @Test
    void update_whileDraft_changingTheType_checksThePicksAndOvertimeAgainstTheNewType() {
        Vacancy vacancy = draftVacancy(); // DAILY
        vacancy.updatePayTerms(true, vacancy.getPayoutFrequency(), List.of()); // overtime on: Daily offers it
        stubForUpdate(vacancy);
        org.mockito.Mockito.doThrow(new BusinessRuleException("Overtime can’t be allowed: the Piece Rate Pay Structure "
                        + "in force has no active Overtime Pay. Turn overtime off."))
                .when(payTerms).checkDraftPayTerms(PayStructureType.PIECE_RATE, List.of(), true);

        assertThatThrownBy(() -> service().update(UUID.randomUUID(), withVacancyType(vacancy, VacancyType.PIECE_RATE)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Piece Rate Pay Structure");
        assertThat(vacancy.getVacancyType()).isEqualTo(VacancyType.DAILY);
        verify(payTerms, never()).checkDraftPayTerms(eq(PayStructureType.DAILY), any(), anyBoolean());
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
        return otherActiveAssignmentAcceptedAt(otherVacancyId, workerId, otherStart.atStartOfDay(clock.getZone()).toInstant(),
                otherStart, otherEnd);
    }

    /**
     * Another active 09:00-17:00 booking of the worker, on a vacancy running {@code otherVacancyStart} to
     * {@code otherEnd}, accepted at {@code acceptedAt}: its days start on its day 1 (plan §18 AO-Q4).
     */
    private VacancyAssignmentSummary otherActiveAssignmentAcceptedAt(UUID otherVacancyId, UUID workerId, Instant acceptedAt,
                                                                    LocalDate otherVacancyStart, LocalDate otherEnd) {
        return new VacancyAssignmentSummary(UUID.randomUUID(), otherVacancyId, workerId, UUID.randomUUID(), true,
                acceptedAt, VacancyType.DAILY, LocalTime.of(9, 0), LocalTime.of(17, 0),
                Set.of(), new BigDecimal("600.00"), false, PayoutFrequency.DAILY, null, null,
                false, true, otherEnd, null, null, otherVacancyStart, null, null, 30, true, null);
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
                false, PayoutFrequency.DAILY, null, null, false, true, originalEnd.plusDays(20), null, null,
                originalEnd.plusDays(3), originalEnd.plusDays(5).atStartOfDay(clock.getZone()).toInstant(),
                AssignmentEndedReason.COMPANY_REMOVAL, 30, true, null);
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
    void update_endDateExtension_takesEveryBookedWorkersLock_afterTheVacancyLock_inIdOrder_beforeCheckingTheirBookings() {
        // Plan §18 BC-7: the same per-worker lock a direct assign takes, so neither can slip in between the other's
        // check and its write. Taken once per worker, sorted by id (a fixed order, so two extensions can't deadlock).
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate extended = vacancy.getEndDate().plusDays(10);
        UUID vacancyId = UUID.randomUUID();
        UUID workerA = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        UUID workerB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        when(applications.findByVacancyIdAndStatusAndAssignmentEndedAtIsNull(any(), eq(VacancyApplicationStatus.ACCEPTED)))
                .thenReturn(List.of(activeApplicationOn(vacancyId, workerB), activeApplicationOn(vacancyId, workerA)));

        service().update(vacancyId, withEndDate(vacancy, extended));

        InOrder order = inOrder(vacancies, applications, assignmentLookup);
        order.verify(vacancies).findByIdForUpdate(vacancyId);
        order.verify(applications).lockWorkerBookings(WorkerBookings.lockKey(workerA));
        order.verify(applications).lockWorkerBookings(WorkerBookings.lockKey(workerB));
        order.verify(assignmentLookup, atLeastOnce()).applicationIdsForWorker(any());
        verify(applications, times(2)).lockWorkerBookings(anyLong());
    }

    @Test
    void update_endDateExtension_otherAssignmentAcceptedBeforeItsVacancyStarts_countsFromThatStart_noFalseConflict() {
        // Plan §18 AO-Q4: the other booking's days start on its day 1 - its vacancy's start date, 15 Jan 2027, after the
        // extended window (1 to 10 Jan 2027) - not on the day the worker was accepted for it (26 Nov 2026).
        Vacancy vacancy = draftVacancy();
        publishFixture(vacancy);
        LocalDate extended = vacancy.getEndDate().plusDays(10); // 2027-01-10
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
                otherActiveAssignmentAcceptedAt(UUID.randomUUID(), workerId, Instant.parse("2026-11-26T10:00:00Z"),
                        LocalDate.of(2027, 1, 15), LocalDate.of(2027, 2, 28))));

        service().update(vacancyId, withEndDate(vacancy, extended));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_endDateExtension_otherAssignmentWithNoWorkingDay_isNoConflict() {
        // Plan §18 AO-Q4: accepted at 18:00 on 25 Nov, after the last 09:00-17:00 shift of a vacancy ending that day,
        // the other booking's day 1 (26 Nov) is after its end date. It books no day, so it can't overlap the extended
        // window (21 Nov to 10 Dec) although its dates touch it.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), null,
                null);
        publishFixture(vacancy);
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
                otherActiveAssignmentAcceptedAt(UUID.randomUUID(), workerId, Instant.parse("2026-11-25T18:00:00Z"),
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 25))));

        // On its end date (20 Nov): an extension after it is refused (plan §18 BC-1).
        service(Clock.fixed(Instant.parse("2026-11-20T06:00:00Z"), ZoneOffset.UTC))
                .update(vacancyId, withEndDate(vacancy, LocalDate.of(2026, 12, 10)));

        verify(assignmentEndingService, never()).endAssignment(any(), any(), any());
    }

    @Test
    void update_extendingAVacancyWhoseEndDateHasPassed_isRefused_andChangesNothing() {
        // Plan §18 BC-1: the vacancy ended on 20 Nov and today is 27 Nov. Extending it would leave 21-26 Nov unbooked
        // days that the close-out marks absent for every booked worker (and auto-exits them), so it is refused.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), null,
                null);
        publishFixture(vacancy);
        UUID vacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(vacancyId, withEndDate(vacancy, LocalDate.of(2026, 12, 10))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy ended on 2026-11-20, so its end date can't be extended any more. Create a new "
                        + "vacancy for the new dates.");

        assertThat(vacancy.getEndDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        verify(vacancies, never()).save(any());
        verify(applications, never()).lockWorkerBookings(anyLong());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void update_anExpiredVacancy_isRefused() {
        // Plan §18 BC-5: an expired vacancy, like a cancelled one, is never edited; the company gets a new one.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 20), null,
                null);
        publishFixture(vacancy);
        vacancy.expire();
        UUID vacancyId = UUID.randomUUID();
        stubVacancyId(vacancy, vacancyId);
        stubForUpdate(vacancy);

        assertThatThrownBy(() -> service().update(vacancyId, withEndDate(vacancy, LocalDate.of(2026, 11, 20))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("This vacancy is expired (EXPIRED), so it can't be edited. Create a new vacancy instead.");
        verify(vacancies, never()).save(any());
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

    // ---- update(): unknown vacancy -------------------------------------------------------------------------------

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

    // ---- publish(): the trial must fit inside the vacancy's working days (plan §18 AJ-6) ---------------------

    @Test
    void publish_salaryTrialLongerThanTheWorkingDays_isRefused_andNothingIsStamped() {
        // Tuesday 1 Dec 2026 only: 1 working day.
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 1), 2, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (2 days) doesn't fit this vacancy: on 2026-12-01 it has 1 working day (week-off "
                        + "and festival days not counted), and a worker passes a trial only by working longer than it. "
                        + "Shorten the trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
        verify(statusHistory, never()).save(any());
    }

    @Test
    void publish_salaryTrial_exactlyAsLongAsTheWorkingDays_isRefused_aTrialIsPassedOnlyByWorkingLongerThanIt() {
        // Sat 5 to Mon 7 Dec 2026 with Sunday off: 2 working days, exactly a 2-day trial (a worker who works both
        // days in full has worked the trial, not passed it: attendance needs more, e.g. 4h01m for a 4-hour trial).
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 12, 5),
                LocalDate.of(2026, 12, 7), 2, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (2 days) doesn't fit this vacancy: from 2026-12-05 to 2026-12-07 it has 2 "
                        + "working days (week-off and festival days not counted), and a worker passes a trial only by working longer "
                        + "than it. Shorten the trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_salaryTrial_weekOffDaysDontCount_butATrialWithADayToSparePublishes() {
        // Sat 5 to Tue 8 Dec 2026 with Sunday off: 3 working days (Sat, Mon, Tue) for a 2-day trial.
        Vacancy fits = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 12, 5),
                LocalDate.of(2026, 12, 8), 2, null);
        stubForUpdate(fits);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        service().publish(UUID.randomUUID());

        assertThat(fits.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_hourTrialLongerThanWorkingDaysTimesPaidHours_isRefused() {
        // The spec's example: a 1-day vacancy with a 3-hour paid shift can never pass a 4-hour trial.
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1),
                null, 4);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("3"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (4 hours) doesn't fit this vacancy: on 2026-12-01 it has 3 h of paid work (1 "
                        + "working day x 3 h), and a worker passes a trial only by working longer than it. Shorten the "
                        + "trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_hourTrial_exactlyFillingTheWorkingDays_isRefused() {
        // Sat 5 to Mon 7 Dec 2026 with Sunday off: 2 working days x 2.5 paid hours = 5 hours, exactly the trial.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 5),
                LocalDate.of(2026, 12, 7), null, 5);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("2.5"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "8");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (5 hours) doesn't fit this vacancy: from 2026-12-05 to 2026-12-07 it has 5 h of "
                        + "paid work (2 working days x 2 h 30 min), and a worker passes a trial only by working longer "
                        + "than it. Shorten the trial or extend the vacancy.");
    }

    @Test
    void publish_hourTrial_withPaidHoursToSpare_publishes() {
        // Sat 5 to Tue 8 Dec 2026 with Sunday off: 3 working days x 2.5 paid hours = 7.5 hours for a 5-hour trial.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 5),
                LocalDate.of(2026, 12, 8), null, 5);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("2.5"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "8");

        service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_hourTrial_onAShiftWithNoPaidHours_isRefused() {
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                null, 1);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("0"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (1 hour) can't be passed: this vacancy's shift has no paid hours.");
    }

    @Test
    void publish_withoutATrial_isNeverCheckedForFit() {
        Vacancy vacancy = withDatesAndTrial(draftVacancy(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1),
                null, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("0"));

        service().publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_hourTrial_isComparedInWholeMinutes_soAShiftOf7h40ExactlyFillingTheTrialIsRefused() {
        // Tue 1 to Thu 3 Dec 2026: 3 working days x 7 h 40 min = 23 h, exactly a 23-hour trial. Payroll's hours are
        // 7.666...667 (34 digits, rounded up), so comparing in hours would find 23.000...001 and let it through.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 3), null, 23);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("7.666666666666666666666666666666667"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "24");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (23 hours) doesn't fit this vacancy: from 2026-12-01 to 2026-12-03 it has 23 h "
                        + "of paid work (3 working days x 7 h 40 min), and a worker passes a trial only by working "
                        + "longer than it. Shorten the trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_hourTrial_turnsPayrollsHoursBackIntoTheExactMinutes_soA3h20ShiftReads3h20NotOneMinuteLess() {
        // 3 h 20 min is 3.333...333 hours (34 digits, rounded down), which is 199.99...98 minutes: cutting off the
        // fraction would make it 3 h 19 min.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 1), null, 4);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("3.333333333333333333333333333333333"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (4 hours) doesn't fit this vacancy: on 2026-12-01 it has 3 h 20 min of paid "
                        + "work (1 working day x 3 h 20 min), and a worker passes a trial only by working longer than "
                        + "it. Shorten the trial or extend the vacancy.");
    }

    @Test
    void publish_countsOnlyTheDaysFromToday_whenTheStartDateHasPassed() {
        // Today is Fri 27 Nov 2026. Mon 23 to Sat 28 Nov with Sunday off has 6 working days, but nobody can join
        // before publish: only Fri 27 and Sat 28 are left, exactly a 2-day trial.
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 11, 23),
                LocalDate.of(2026, 11, 28), 2, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (2 days) doesn't fit this vacancy: from 2026-11-27 to 2026-11-28 it has 2 "
                        + "working days (week-off and festival days not counted), and a worker passes a trial only by working longer "
                        + "than it. Shorten the trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_aTrialOnAVacancyWhoseEndDateHasPassed_isRefused() {
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 26), 1, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (1 day) doesn't fit this vacancy: a worker joining now would start on 2026-11-27, "
                        + "after its end date (2026-11-26), so no worker can work it. Extend the vacancy.");
    }

    @Test
    void publish_anHourTrialOnAVacancyWhoseEndDateHasPassed_isRefused() {
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 26), null, 4);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("7.5"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (4 hours) doesn't fit this vacancy: a worker joining now would start on "
                        + "2026-11-27, after its end date (2026-11-26), so no worker can work it. Extend the vacancy.");
    }

    @Test
    void publish_afterTodaysShiftHasEnded_countsTheDaysAWorkerCanStillJoinFromTomorrow() {
        // 18:00 on Fri 27 Nov 2026, after the day's 09:00-17:00 shift ended: a worker accepted now starts on Sat 28 Nov
        // (plan §18 AO-Q4), so Mon 23 to Sat 28 Nov leaves them one working day - exactly a 1-day trial.
        Clock evening = Clock.fixed(Instant.parse("2026-11-27T18:00:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 11, 23),
                LocalDate.of(2026, 11, 28), 1, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service(evening).publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (1 day) doesn't fit this vacancy: on 2026-11-28 it has 1 working day (week-off "
                        + "and festival days not counted), and a worker passes a trial only by working longer than it. "
                        + "Shorten the trial or extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_whileTodaysShiftStillRuns_countsToday() {
        // 16:59 on Fri 27 Nov: the shift still takes a check-in, so a worker accepted now starts today - Fri 27 and
        // Sat 28 Nov are 2 working days, more than the 1-day trial.
        Clock beforeTheShiftEnds = Clock.fixed(Instant.parse("2026-11-27T16:59:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 11, 23),
                LocalDate.of(2026, 11, 28), 1, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        service(beforeTheShiftEnds).publish(UUID.randomUUID());

        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.PUBLISHED);
    }

    @Test
    void publish_onItsEndDateAfterTheLastShiftEnded_isRefused_aWorkerJoiningNowWouldStartTheNextDay() {
        Clock evening = Clock.fixed(Instant.parse("2026-11-27T18:00:00Z"), ZoneOffset.UTC);
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 11, 20),
                LocalDate.of(2026, 11, 27), 1, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2");

        assertThatThrownBy(() -> service(evening).publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("The trial (1 day) doesn't fit this vacancy: a worker joining now would start on 2026-11-28, "
                        + "after its end date (2026-11-27), so no worker can work it. Extend the vacancy.");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
    }

    @Test
    void publish_trialOverTheCapInForceToday_isRefused_evenIfItWasWithinTheCapWhenTheDraftWasSaved() {
        // Saved as a 5-hour trial under a cap of 5; the cap in force on publish day is 4. After publish the trial
        // can't change any more (Tier 1), so publish is the last chance to catch it.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31), null, 5);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("7.5"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0000"); // a NUMERIC(14,4) setting, as the database gives it

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodHours' (5) exceeds the maximum allowed for a non-SALARY vacancy (4 hours).");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
        verify(statusHistory, never()).save(any());
        verify(payrollSettingLookup).getNumber(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, LocalDate.of(2026, 11, 27));
    }

    @Test
    void publish_checksTheTrialCapAfterPayrollsLock_andBeforeTheFit() {
        // A 5-hour trial over today's cap of 4 that doesn't fit one 4-hour day either: the cap is reported (plan §18
        // AK-11), so an admin who extends the vacancy isn't refused again for the cap.
        Vacancy vacancy = withDatesAndTrial(hourlyVacancy(new BigDecimal("120.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 1), null, 5);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours("4"));
        stubSetting(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, "4.0000");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodHours' (5) exceeds the maximum allowed for a non-SALARY vacancy (4 hours).");
        InOrder order = inOrder(payTerms, payrollSettingLookup);
        order.verify(payTerms).lockAtPublish(any(), any(), any());
        order.verify(payrollSettingLookup).getNumber(PayrollSettingKey.TRIAL_MAX_HOURS_OTHER, LocalDate.of(2026, 11, 27));
    }

    @Test
    void publish_aSalaryTrialOverTheCapInForceToday_namesTheCapInWholeDays() {
        Vacancy vacancy = withDatesAndTrial(salaryVacancy(new BigDecimal("30000.00")), LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31), 3, null);
        stubForUpdate(vacancy);
        stubNamesHappyPath();
        stubCap(null);
        stubLock(quoteWithPayableHours(null));
        stubSetting(PayrollSettingKey.TRIAL_MAX_DAYS_SALARY, "2.0000");

        assertThatThrownBy(() -> service().publish(UUID.randomUUID()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("'trialPeriodDays' (3) exceeds the maximum allowed for a SALARY vacancy (2 days).");
        assertThat(vacancy.getStatus()).isEqualTo(VacancyStatus.DRAFT);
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
        return new VacancySearchCriteria(null, null, null, null, null, null);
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
