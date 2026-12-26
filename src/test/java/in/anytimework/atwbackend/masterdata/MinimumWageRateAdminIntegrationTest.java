package in.anytimework.atwbackend.masterdata;

import in.anytimework.atwbackend.masterdata.api.admin.AdminMinimumWageRateController;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRatePreviewResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.MinimumWageRateResponse;
import in.anytimework.atwbackend.masterdata.api.admin.dto.SkillCategoryResponse;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRatePreviewView;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateSearchCriteria;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateChangedEvent;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateDetails;
import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageRateLookupService;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.State;
import in.anytimework.atwbackend.masterdata.domain.StateRepository;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.BulkActionResult;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end coverage for minimum-wage-rate create/preview/status/resolve/history against the real local Postgres -
 * in particular the step 2d rules (payroll redesign, plan §18 AS-34): a new rate starts tomorrow or later; a date that
 * has already started is saved only as a late government notice (Super Admin, with a reason), which replaces the
 * ACTIVE rate of its date; only a rate that hasn't started can be switched off, and a rate switched off stays off.
 * Effective-dated resolution must still pick the right version as of a date.
 *
 * <p>Dates are relative to the application's {@link Clock} (today, today + 1, today − 30, ...), never fixed calendar
 * dates, because the rules depend on today. History a test needs before today goes straight through the repository
 * ({@link #savedDirectly}), as the dev seed and the payroll test fixtures do: the service takes it only as a late
 * notice.</p>
 *
 * <p>{@code @Transactional}: every test rolls back, so nothing is left in the shared test database. That also keeps
 * the change notices out: saving or withdrawing a rate publishes {@link MinimumWageRateChangedEvent}, recorded here
 * ({@code @RecordApplicationEvents}), but the save never commits, so payroll's after-commit change-notice listener
 * never runs for these rates (as in {@code StatutoryServiceIntegrationTest}).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RecordApplicationEvents
class MinimumWageRateAdminIntegrationTest {

    /** How the minimum wage texts write a date ({@code 1 Apr 2027}). */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private static final String STARTED_CANT_BE_SWITCHED_OFF = "A minimum wage that has already started can't be "
            + "switched off: it is history for the days it covered. To correct it, a Super Admin saves a late government "
            + "notice for the same date.";
    private static final String SWITCHED_OFF_STAYS_OFF = "A minimum wage that was switched off stays off. Create it "
            + "again with a future date, or a Super Admin saves a late government notice.";
    private static final String LATE_NOTICE_NEEDS_A_REASON = "A late government notice needs a reason, for example the "
            + "government notification's number and date.";
    private static final String LATE_NOTICE_FOR_A_FUTURE_DATE = "A late government notice starts today or earlier. "
            + "For a future date, leave the late-notice option off.";
    private static final String REASON = "Labour Department notification F.7 of 5 Dec 2026, received late";

    @Autowired
    private MinimumWageRateService minimumWageRateService;
    @Autowired
    private AdminMinimumWageRateController controller;
    @Autowired
    private MinimumWageRateLookupService lookup;
    @Autowired
    private MinimumWageRateRepository rateRepository;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private StateRepository states;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private Clock clock;
    @Autowired
    private ApplicationEvents events;

    @AfterEach
    void clearTheSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private static String date(LocalDate day) {
        return DAY.format(day);
    }

    private UUID stateIdByCode(String code) {
        return states.findAll().stream().filter(s -> s.getCode().equals(code)).findFirst()
                .map(State::getId).orElseThrow();
    }

    private UUID rajasthanId() {
        return stateIdByCode("RJ");
    }

    private SkillCategoryResponse newSkillCategory(String label) {
        return skillCategoryService.create(new CreateSkillCategoryRequest(label + " " + unique()));
    }

    private UUID createSkillCategory(String label) {
        return newSkillCategory(label).id();
    }

    /** A normal (future-dated) rate request. */
    private static CreateMinimumWageRateRequest rate(UUID stateId, UUID categoryId, String rate, LocalDate from) {
        return new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal(rate), from);
    }

    /** A late government notice request. */
    private static CreateMinimumWageRateRequest lateNotice(UUID stateId, UUID categoryId, String rate, LocalDate from,
                                                           String reason) {
        return new CreateMinimumWageRateRequest(stateId, categoryId, new BigDecimal(rate), from, true, reason);
    }

    /** A rate of any date straight through the repository (history before today), as the dev seed does. */
    private MinimumWageRate savedDirectly(UUID stateId, UUID categoryId, String rate, LocalDate from) {
        return rateRepository.saveAndFlush(new MinimumWageRate(stateId, categoryId, new BigDecimal(rate), from));
    }

    private List<MinimumWageRateResponse> historyOf(UUID categoryId) {
        return minimumWageRateService.list(new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                PageRequest.of(0, 100)).content();
    }

    private List<MinimumWageRateChangedEvent> changeEvents() {
        return events.stream(MinimumWageRateChangedEvent.class).toList();
    }

    private static MinimumWageRateChangedEvent saved(UUID rateId) {
        return new MinimumWageRateChangedEvent(rateId, MinimumWageRateChangedEvent.Kind.SAVED);
    }

    private static MinimumWageRateChangedEvent withdrawn(UUID rateId) {
        return new MinimumWageRateChangedEvent(rateId, MinimumWageRateChangedEvent.Kind.WITHDRAWN);
    }

    /**
     * Runs {@code action} under a simulated JWT with these authorities, put through the real
     * {@link JwtAuthenticationConverter} so {@code PermissionChecker} sees what production would (copied from
     * {@code PayStructureTestClient.actingAs}). No admin row is needed: a minimum wage rate stores only the name.
     */
    private <T> T actingAs(boolean superAdmin, List<String> authorities, Supplier<T> action) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", UUID.randomUUID().toString())
                .claim("super_admin", superAdmin)
                .claim("authorities", authorities)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private <T> T asSuperAdmin(Supplier<T> action) {
        return actingAs(true, List.of("SUPER_ADMIN"), action);
    }

    private <T> T asStaffWith(List<String> permissionCodes, Supplier<T> action) {
        return actingAs(false, permissionCodes, action);
    }

    // ===================================================================================== create: future dates

    @Test
    void create_aFutureRate_isSaved_withOrWithoutAReason_andPublishesSaved() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Unskilled");

        MinimumWageRateResponse tomorrow = minimumWageRateService.create(
                rate(stateId, categoryId, "450.00", today().plusDays(1)));
        MinimumWageRateResponse withReason = minimumWageRateService.create(new CreateMinimumWageRateRequest(stateId,
                categoryId, new BigDecimal("470.00"), today().plusDays(30), false, "  Notification F.12 of 20 Dec 2026  "));

        assertThat(tomorrow.status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(tomorrow.lateNotice()).isFalse();
        assertThat(tomorrow.reason()).isNull();
        assertThat(tomorrow.replacesRateId()).isNull();
        assertThat(tomorrow.stateName()).isNotBlank();
        assertThat(tomorrow.skillCategoryName()).isNotBlank();
        assertThat(withReason.lateNotice()).isFalse();
        assertThat(withReason.reason()).as("trimmed").isEqualTo("Notification F.12 of 20 Dec 2026");
        MinimumWageRateResponse fetched = minimumWageRateService.get(withReason.id());
        assertThat(fetched.minDailyRate()).isEqualByComparingTo("470.00");
        assertThat(fetched.reason()).isEqualTo("Notification F.12 of 20 Dec 2026");
        assertThat(changeEvents()).containsExactly(saved(tomorrow.id()), saved(withReason.id()));
    }

    @Test
    void create_forTodayOrAPastDate_withoutTheLateNoticeOption_isRefused() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("PastDate");
        String refusal = "A minimum wage starts from tomorrow (" + date(today().plusDays(1)) + ") or later. A date "
                + "that has already started is saved only as a late government notice (Super Admin, with a reason).";

        assertThatThrownBy(() -> minimumWageRateService.create(rate(stateId, categoryId, "450.00", today())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> minimumWageRateService.create(rate(stateId, categoryId, "450.00", today().minusDays(30))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(new CreateMinimumWageRateRequest(
                stateId, categoryId, new BigDecimal("450.00"), today().minusDays(30), false, REASON))))
                .as("a Super Admin with a reason still needs the late-notice option")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(refusal);
        assertThat(historyOf(categoryId)).isEmpty();
        assertThat(changeEvents()).isEmpty();
    }

    @Test
    void create_withSameStateCategoryAndEffectiveDate_isAConflict_untilTheFirstIsSwitchedOff() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Skilled");
        LocalDate effectiveFrom = today().plusDays(30);
        MinimumWageRateResponse first = minimumWageRateService.create(rate(stateId, categoryId, "500.00", effectiveFrom));

        assertThatThrownBy(() -> minimumWageRateService.create(rate(stateId, categoryId, "510.00", effectiveFrom)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("An active rate for this state and skill category already starts on " + date(effectiveFrom)
                        + ". Switch it off first (only a rate that hasn't started can be switched off), then create the "
                        + "new one.");

        minimumWageRateService.updateStatus(first.id(), ActiveStatus.INACTIVE);
        MinimumWageRateResponse corrected = minimumWageRateService.create(rate(stateId, categoryId, "510.00", effectiveFrom));
        assertThat(minimumWageRateService.resolveEffective(stateId, categoryId, effectiveFrom).id()).isEqualTo(corrected.id());
    }

    @Test
    void create_withSameStateCategoryButDifferentEffectiveDate_isANewVersion() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Semi-skilled");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(10)));

        MinimumWageRateResponse secondVersion = minimumWageRateService.create(
                rate(stateId, categoryId, "420.00", today().plusDays(40)));

        assertThat(secondVersion.minDailyRate()).isEqualByComparingTo("420.00");
        assertThat(historyOf(categoryId)).hasSize(2);
    }

    @Test
    void create_withUnknownState_isRejected() {
        UUID categoryId = createSkillCategory("Driver");

        assertThatThrownBy(() -> minimumWageRateService.create(
                rate(UUID.randomUUID(), categoryId, "400.00", today().plusDays(10))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Unknown state.");
    }

    @Test
    void create_withUnknownSkillCategory_isRejected() {
        UUID stateId = rajasthanId();

        assertThatThrownBy(() -> minimumWageRateService.create(
                rate(stateId, UUID.randomUUID(), "400.00", today().plusDays(10))))
                .isInstanceOf(ValidationException.class)
                .hasMessage("Unknown skill category.");
    }

    @Test
    void create_aRateEqualToTheOneInForceOnItsDate_isRefused() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("SameRate");
        savedDirectly(stateId, categoryId, "400.00", today().minusDays(60));
        LocalDate future = today().plusDays(10);
        LocalDate past = today().minusDays(5);

        assertThatThrownBy(() -> minimumWageRateService.create(rate(stateId, categoryId, "400.00", future)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("₹400.00 a day is already the minimum wage in force on " + date(future) + ".");
        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "400", past, REASON))))
                .as("a late notice too, whatever the scale")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("₹400.00 a day is already the minimum wage in force on " + date(past) + ".");
        assertThat(minimumWageRateService.create(rate(stateId, categoryId, "400.01", future)).minDailyRate())
                .isEqualByComparingTo("400.01");
    }

    // ================================================================================= late government notices

    @Test
    void aLateNotice_byASuperAdmin_withAReason_isSaved_forAPastDateOrToday() {
        UUID stateId = rajasthanId();
        UUID categoryA = createSkillCategory("LateNoticePast");
        UUID categoryB = createSkillCategory("LateNoticeToday");
        LocalDate past = today().minusDays(30);

        MinimumWageRateResponse pastNotice = asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryA, "450.00", past, "  " + REASON + " ")));
        MinimumWageRateResponse todaysNotice = asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryB, "460.00", today(), "Notification F.8, received this morning")));

        assertThat(pastNotice.status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(pastNotice.lateNotice()).isTrue();
        assertThat(pastNotice.reason()).as("trimmed").isEqualTo(REASON);
        assertThat(pastNotice.replacesRateId()).as("its date had no rate").isNull();
        assertThat(todaysNotice.lateNotice()).isTrue();
        assertThat(todaysNotice.reason()).isEqualTo("Notification F.8, received this morning");
        assertThat(lookup.resolve(stateId, categoryA, past).orElseThrow().id()).isEqualTo(pastNotice.id());
        assertThat(lookup.resolve(stateId, categoryB, today()).orElseThrow().id()).isEqualTo(todaysNotice.id());
        MinimumWageRateDetails details = lookup.details(pastNotice.id()).orElseThrow();
        assertThat(details.lateNotice()).isTrue();
        assertThat(details.reason()).isEqualTo(REASON);
        assertThat(details.rateBefore()).as("no rate was in force before it").isNull();
        assertThat(changeEvents()).containsExactly(saved(pastNotice.id()), saved(todaysNotice.id()));
    }

    @Test
    void aLateNotice_withoutAReason_isRefused() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("LateNoticeNoReason");

        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "450.00", today().minusDays(5), null))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(LATE_NOTICE_NEEDS_A_REASON);
        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "450.00", today().minusDays(5), "   "))))
                .as("blank counts as none")
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(LATE_NOTICE_NEEDS_A_REASON);
        assertThat(historyOf(categoryId)).isEmpty();
    }

    @Test
    void aLateNotice_forAFutureDate_isRefused() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("LateNoticeFuture");

        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "450.00", today().plusDays(1), REASON))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(LATE_NOTICE_FOR_A_FUTURE_DATE);
        assertThat(historyOf(categoryId)).isEmpty();
    }

    /**
     * {@code minimum_wage.create} opens the endpoints, but a late notice also needs a Super Admin: the service refuses
     * it with {@link AccessDeniedException}, which {@code GlobalExceptionHandler} turns into a 403.
     */
    @Test
    void aLateNotice_bySomeoneWhoIsntASuperAdmin_isRefused_evenWithMinimumWageCreate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("LateNoticeStaff");
        CreateMinimumWageRateRequest request = lateNotice(stateId, categoryId, "450.00", today().minusDays(5), REASON);
        List<String> create = List.of("minimum_wage.view", "minimum_wage.create");

        assertThatThrownBy(() -> asStaffWith(create, () -> minimumWageRateService.create(request)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessage("Only a Super Admin can save a late government notice.");
        assertThatThrownBy(() -> asStaffWith(create, () -> minimumWageRateService.preview(request)))
                .as("the preview too")
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asStaffWith(create, () -> controller.create(request)))
                .as("through the endpoint")
                .isInstanceOf(AccessDeniedException.class);
        assertThat(historyOf(categoryId)).isEmpty();
        assertThat(changeEvents()).isEmpty();
    }

    @Test
    void aLateNotice_onTheDateOfAnActiveRate_replacesIt_andTheLookupResolvesTheNewRate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("LateNoticeReplace");
        LocalDate noticeDate = today().minusDays(30);
        MinimumWageRate earlier = savedDirectly(stateId, categoryId, "400.00", today().minusDays(60));
        MinimumWageRate replaced = savedDirectly(stateId, categoryId, "450.00", noticeDate);

        MinimumWageRateResponse notice = asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "480.00", noticeDate, REASON)));

        assertThat(notice.status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(notice.lateNotice()).isTrue();
        assertThat(notice.replacesRateId()).isEqualTo(replaced.getId());
        assertThat(minimumWageRateService.get(replaced.getId()).status()).as("the replaced rate is switched off")
                .isEqualTo(ActiveStatus.INACTIVE);
        assertThat(lookup.resolve(stateId, categoryId, noticeDate).orElseThrow().id()).isEqualTo(notice.id());
        assertThat(lookup.resolve(stateId, categoryId, today()).orElseThrow().minDailyRate()).isEqualByComparingTo("480.00");
        assertThat(lookup.resolve(stateId, categoryId, noticeDate.minusDays(1)).orElseThrow().id())
                .as("the days before keep the earlier rate").isEqualTo(earlier.getId());
        MinimumWageRateDetails details = lookup.details(notice.id()).orElseThrow();
        assertThat(details.active()).isTrue();
        assertThat(details.replacesRateId()).isEqualTo(replaced.getId());
        assertThat(details.rateBefore()).as("the replaced row's rate").isEqualByComparingTo("450.00");
        assertThat(lookup.rateIdsOf(stateId, categoryId)).as("every row of the pair, whatever its status")
                .containsExactlyInAnyOrder(earlier.getId(), replaced.getId(), notice.id());
        assertThat(changeEvents()).as("one SAVED for the notice; the replaced rate isn't withdrawn")
                .containsExactly(saved(notice.id()));
    }

    @Test
    void aLateNotice_withTheRateItWouldReplace_isRefused_andReplacesNothing() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("LateNoticeSameRate");
        MinimumWageRate current = savedDirectly(stateId, categoryId, "450.00", today().minusDays(30));

        assertThatThrownBy(() -> asSuperAdmin(() -> minimumWageRateService.create(
                lateNotice(stateId, categoryId, "450.00", current.getEffectiveFrom(), REASON))))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("₹450.00 a day is already the minimum wage in force on " + date(current.getEffectiveFrom())
                        + ".");
        assertThat(minimumWageRateService.get(current.getId()).status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(historyOf(categoryId)).hasSize(1);
        assertThat(changeEvents()).isEmpty();
    }

    // ============================================================================================ status changes

    @Test
    void switchingOffARateThatHasntStarted_works_publishesWithdrawnOnce_andItsDatesFallBack() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Electrician");
        savedDirectly(stateId, categoryId, "400.00", today().minusDays(60));
        MinimumWageRateResponse future = minimumWageRateService.create(
                rate(stateId, categoryId, "460.00", today().plusDays(10)));

        MinimumWageRateResponse off = minimumWageRateService.updateStatus(future.id(), ActiveStatus.INACTIVE);
        MinimumWageRateResponse again = minimumWageRateService.updateStatus(future.id(), ActiveStatus.INACTIVE);

        assertThat(off.status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(again.status()).as("already off: nothing changes").isEqualTo(ActiveStatus.INACTIVE);
        assertThat(minimumWageRateService.resolveEffective(stateId, categoryId, today().plusDays(20)).minDailyRate())
                .isEqualByComparingTo("400.00");
        assertThat(changeEvents()).containsExactly(saved(future.id()), withdrawn(future.id()));
    }

    @Test
    void switchingOffARateThatHasStarted_isRefused_todayIncluded() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("StartedRate");
        MinimumWageRate past = savedDirectly(stateId, categoryId, "400.00", today().minusDays(10));
        MinimumWageRate startsToday = savedDirectly(stateId, categoryId, "410.00", today());

        assertThatThrownBy(() -> minimumWageRateService.updateStatus(past.getId(), ActiveStatus.INACTIVE))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(STARTED_CANT_BE_SWITCHED_OFF);
        assertThatThrownBy(() -> minimumWageRateService.updateStatus(startsToday.getId(), ActiveStatus.INACTIVE))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(STARTED_CANT_BE_SWITCHED_OFF);
        assertThat(minimumWageRateService.get(past.getId()).status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(minimumWageRateService.get(startsToday.getId()).status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(changeEvents()).isEmpty();
    }

    @Test
    void switchingOn_isRefused_forARateSwitchedOff_andChangesNothingForAnActiveRate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("SwitchOn");
        MinimumWageRateResponse future = minimumWageRateService.create(
                rate(stateId, categoryId, "460.00", today().plusDays(10)));
        minimumWageRateService.updateStatus(future.id(), ActiveStatus.INACTIVE);
        MinimumWageRateResponse active = minimumWageRateService.create(
                rate(stateId, categoryId, "470.00", today().plusDays(20)));

        assertThatThrownBy(() -> minimumWageRateService.updateStatus(future.id(), ActiveStatus.ACTIVE))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage(SWITCHED_OFF_STAYS_OFF);
        assertThat(minimumWageRateService.get(future.id()).status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(minimumWageRateService.updateStatus(active.id(), ActiveStatus.ACTIVE).status())
                .as("already on: nothing changes").isEqualTo(ActiveStatus.ACTIVE);
        assertThat(changeEvents()).containsExactly(saved(future.id()), withdrawn(future.id()), saved(active.id()));
    }

    @Test
    void bulkUpdateStatus_givesEachRefusedIdItsReason_andChangesTheOthers() {
        UUID stateId = rajasthanId();
        UUID categoryA = createSkillCategory("BulkStatusA");
        UUID categoryB = createSkillCategory("BulkStatusB");
        MinimumWageRateResponse futureA = minimumWageRateService.create(
                rate(stateId, categoryA, "400.00", today().plusDays(10)));
        MinimumWageRateResponse futureB = minimumWageRateService.create(
                rate(stateId, categoryB, "410.00", today().plusDays(10)));
        MinimumWageRate started = savedDirectly(stateId, categoryA, "390.00", today().minusDays(10));
        UUID bogusId = UUID.randomUUID();

        BulkActionResult off = minimumWageRateService.bulkUpdateStatus(
                Set.of(futureA.id(), futureB.id(), started.getId(), bogusId), ActiveStatus.INACTIVE);

        assertThat(off.successCount()).isEqualTo(2);
        assertThat(off.failures()).containsExactlyInAnyOrder(
                new BulkActionFailure(started.getId(), STARTED_CANT_BE_SWITCHED_OFF),
                new BulkActionFailure(bogusId, "Not found"));
        assertThat(minimumWageRateService.get(futureA.id()).status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(minimumWageRateService.get(futureB.id()).status()).isEqualTo(ActiveStatus.INACTIVE);
        assertThat(minimumWageRateService.get(started.getId()).status()).isEqualTo(ActiveStatus.ACTIVE);
        assertThat(changeEvents()).filteredOn(e -> e.kind() == MinimumWageRateChangedEvent.Kind.WITHDRAWN)
                .extracting(MinimumWageRateChangedEvent::minimumWageRateId)
                .containsExactlyInAnyOrder(futureA.id(), futureB.id());

        BulkActionResult on = minimumWageRateService.bulkUpdateStatus(Set.of(futureA.id(), started.getId()),
                ActiveStatus.ACTIVE);

        assertThat(on.successCount()).as("the rate already on: nothing to change").isEqualTo(1);
        assertThat(on.failures()).containsExactly(new BulkActionFailure(futureA.id(), SWITCHED_OFF_STAYS_OFF));
    }

    // ================================================================================================== preview

    @Test
    void preview_showsBeforeAfterChangesWarningsAndImpact_andSavesNothing() {
        UUID stateId = rajasthanId();
        String stateName = states.findById(stateId).orElseThrow().getName();
        SkillCategoryResponse category = newSkillCategory("PreviewTarget");
        savedDirectly(stateId, category.id(), "400.00", today().minusDays(60));
        LocalDate later = today().plusDays(60);
        MinimumWageRateResponse laterRate = minimumWageRateService.create(rate(stateId, category.id(), "500.00", later));
        LocalDate from = today().plusDays(30);

        MinimumWageRatePreviewView preview = minimumWageRateService.preview(rate(stateId, category.id(), "450.00", from));

        assertThat(preview.stateId()).isEqualTo(stateId);
        assertThat(preview.stateName()).isEqualTo(stateName);
        assertThat(preview.skillCategoryId()).isEqualTo(category.id());
        assertThat(preview.skillCategoryName()).isEqualTo(category.name());
        assertThat(preview.effectiveFrom()).isEqualTo(from);
        assertThat(preview.lateNotice()).isFalse();
        assertThat(preview.rateBefore()).isEqualByComparingTo("400.00");
        assertThat(preview.rateAfter()).isEqualByComparingTo("450.00");
        assertThat(preview.replacesRateId()).isNull();
        assertThat(preview.changes()).containsExactly("Minimum wage, " + stateName + " · " + category.name()
                + ": ₹400.00 → ₹450.00 a day, from " + date(from) + ".");
        assertThat(preview.warnings()).containsExactly(
                "A later rate already starts on " + date(later) + ": this one counts only until the day before.");
        assertThat(preview.impact()).as("payroll's impact port, present in the full app context").isNotNull();
        assertThat(preview.impact().countedOn()).isEqualTo(from);
        assertThat(preview.impact().companiesNotified()).isTrue();
        assertThat(preview.impact().vacancies()).as("no designation has the new skill category").isZero();
        assertThat(preview.impact().workers()).isZero();
        assertThat(preview.impact().companies()).isZero();
        assertThat(preview.impact().topCompanies()).isEmpty();
        assertThat(historyOf(category.id())).as("nothing saved").hasSize(2);
        assertThat(changeEvents()).as("only the later rate's save").containsExactly(saved(laterRate.id()));
    }

    @Test
    void preview_ofALateNoticeThatReplacesARate_warnsAboutBoth_andChangesNothing() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("PreviewLateNotice");
        LocalDate noticeDate = today().minusDays(30);
        MinimumWageRate current = savedDirectly(stateId, categoryId, "450.00", noticeDate);

        MinimumWageRatePreviewView preview = asSuperAdmin(() -> minimumWageRateService.preview(
                lateNotice(stateId, categoryId, "480.00", noticeDate, REASON)));

        assertThat(preview.lateNotice()).isTrue();
        assertThat(preview.rateBefore()).isEqualByComparingTo("450.00");
        assertThat(preview.rateAfter()).isEqualByComparingTo("480.00");
        assertThat(preview.replacesRateId()).isEqualTo(current.getId());
        assertThat(preview.warnings()).containsExactly(
                "This is a late government notice: the new rate counts from " + date(noticeDate) + ", a date that has "
                        + "already started. Credits already made from that date keep the old minimum wage; nothing is "
                        + "posted automatically, so staff settle them by hand.",
                "It replaces the rate of ₹450.00 a day saved for the same date.");
        assertThat(preview.impact()).isNotNull();
        assertThat(preview.impact().countedOn()).isEqualTo(noticeDate);
        assertThat(minimumWageRateService.get(current.getId()).status()).as("a preview switches nothing off")
                .isEqualTo(ActiveStatus.ACTIVE);
        assertThat(historyOf(categoryId)).hasSize(1);
        assertThat(changeEvents()).isEmpty();
    }

    /**
     * Only the next later rate is compared with the new one: when it is the same amount, saving the new rate would
     * leave it changing nothing on its date, so the preview says so and suggests switching it off (review finding
     * minwage-1, the case of two saves one after the other); when it differs, the usual warning stands, even if a rate
     * after it is the same amount.
     */
    @Test
    void preview_whenTheNextLaterRateIsTheSameAmount_saysItWouldChangeNothingThen() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("PreviewSameLater");
        savedDirectly(stateId, categoryId, "500.00", today().minusDays(60));
        LocalDate next = today().plusDays(60);
        LocalDate afterNext = today().plusDays(90);
        minimumWageRateService.create(rate(stateId, categoryId, "550.00", next));
        minimumWageRateService.create(rate(stateId, categoryId, "600.00", afterNext));
        LocalDate from = today().plusDays(30);

        MinimumWageRatePreviewView same = minimumWageRateService.preview(rate(stateId, categoryId, "550.00", from));
        MinimumWageRatePreviewView different = minimumWageRateService.preview(rate(stateId, categoryId, "600.00",
                from));

        assertThat(same.rateBefore()).isEqualByComparingTo("500.00");
        assertThat(same.warnings()).containsExactly("A later rate already starts on " + date(next) + " and is also "
                + "₹550.00 a day, so it would change nothing then: switch it off if it is no longer needed.");
        assertThat(different.warnings()).as("the next later rate is ₹550.00; the ₹600.00 one after it doesn't count")
                .containsExactly("A later rate already starts on " + date(next)
                        + ": this one counts only until the day before.");
        assertThat(historyOf(categoryId)).as("nothing saved").hasSize(3);
    }

    /** {@code POST /preview} is opened by {@code minimum_wage.create}, like the save; the JSON keeps one shape. */
    @Test
    void previewEndpoint_needsMinimumWageCreate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("PreviewPermission");
        CreateMinimumWageRateRequest request = rate(stateId, categoryId, "450.00", today().plusDays(10));

        assertThatThrownBy(() -> asStaffWith(List.of("minimum_wage.view"), () -> controller.preview(request)))
                .isInstanceOf(AccessDeniedException.class);
        MinimumWageRatePreviewResponse response = asStaffWith(List.of("minimum_wage.create"),
                () -> controller.preview(request).data());

        assertThat(response.rateBefore()).isNull();
        assertThat(response.rateAfter()).isEqualByComparingTo("450.00");
        assertThat(response.impact()).isNotNull();
        assertThat(response.impact().statutoryMoney()).as("statutory previews only").isNull();
        assertThat(historyOf(categoryId)).isEmpty();
    }

    // ========================================================================= resolve, history and current listing

    @Test
    void resolveEffective_picksTheLatestVersionAtOrBeforeTheGivenDate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Mason");
        LocalDate first = today().plusDays(10);
        LocalDate second = today().plusDays(40);
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", first));
        minimumWageRateService.create(rate(stateId, categoryId, "460.00", second));

        assertThat(minimumWageRateService.resolveEffective(stateId, categoryId, first.plusDays(10)).minDailyRate())
                .isEqualByComparingTo("400.00");
        assertThat(minimumWageRateService.resolveEffective(stateId, categoryId, second).minDailyRate())
                .isEqualByComparingTo("460.00");
        assertThat(minimumWageRateService.resolveEffective(stateId, categoryId, second.plusDays(300)).minDailyRate())
                .isEqualByComparingTo("460.00");
        assertThat(lookup.nextActiveFrom(stateId, categoryId, first)).contains(second);
        assertThat(lookup.nextActiveFrom(stateId, categoryId, second)).isEmpty();
    }

    @Test
    void resolveEffective_beforeAnyVersionExists_throwsNotFound() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Welder");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(40)));

        assertThatThrownBy(() -> minimumWageRateService.resolveEffective(stateId, categoryId, today().plusDays(10)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void list_filteredByStateAndSkillCategory_returnsOnlyThatPairsHistory() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Plumber");
        UUID otherCategoryId = createSkillCategory("Carpenter");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(10)));
        minimumWageRateService.create(rate(stateId, categoryId, "420.00", today().plusDays(40)));
        minimumWageRateService.create(rate(stateId, otherCategoryId, "500.00", today().plusDays(10)));

        var history = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(Set.of(stateId), Set.of(categoryId), null), Pageable.unpaged());

        assertThat(history.content()).hasSize(2);
        assertThat(history.content()).allSatisfy(r -> assertThat(r.skillCategoryId()).isEqualTo(categoryId));
    }

    @Test
    void list_withNoFilters_isPaginated() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("Mechanic");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(10)));
        minimumWageRateService.create(rate(stateId, categoryId, "420.00", today().plusDays(40)));

        var firstPage = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(null, null, null), PageRequest.of(0, 1));

        assertThat(firstPage.content()).hasSize(1);
        assertThat(firstPage.totalElements()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void list_filtersWithMultiselect_orWithinAFieldAndAndAcrossFields() {
        UUID rajasthan = rajasthanId();
        UUID maharashtra = stateIdByCode("MH");
        UUID categoryX = createSkillCategory("MultiFilterX");
        UUID categoryY = createSkillCategory("MultiFilterY");
        LocalDate from = today().plusDays(10);
        MinimumWageRateResponse rajasthanCategoryX = minimumWageRateService.create(rate(rajasthan, categoryX, "400.00", from));
        MinimumWageRateResponse rajasthanCategoryY = minimumWageRateService.create(rate(rajasthan, categoryY, "410.00", from));
        // Same two skill categories, but a different state - must be excluded by the stateIds filter
        // below even though it matches the skillCategoryIds filter, proving AND-across-fields.
        minimumWageRateService.create(rate(maharashtra, categoryX, "420.00", from));

        var page = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(Set.of(rajasthan), Set.of(categoryX, categoryY), null),
                PageRequest.of(0, 100));

        // Both categoryX and categoryY rows for rajasthan come back (OR within skillCategoryIds),
        // while the maharashtra/categoryX row is excluded (AND with stateIds).
        assertThat(page.content()).extracting(MinimumWageRateResponse::id)
                .containsExactlyInAnyOrder(rajasthanCategoryX.id(), rajasthanCategoryY.id());
    }

    @Test
    void list_filtersByStatus() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("StatusFilterTarget");
        MinimumWageRateResponse created = minimumWageRateService.create(
                rate(stateId, categoryId, "400.00", today().plusDays(10)));
        minimumWageRateService.updateStatus(created.id(), ActiveStatus.INACTIVE);

        var activeOnly = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), Set.of(ActiveStatus.ACTIVE)),
                PageRequest.of(0, 100)).content();
        assertThat(activeOnly).extracting(MinimumWageRateResponse::id).doesNotContain(created.id());

        var inactiveOnly = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), Set.of(ActiveStatus.INACTIVE)),
                PageRequest.of(0, 100)).content();
        assertThat(inactiveOnly).extracting(MinimumWageRateResponse::id).containsExactly(created.id());
    }

    @Test
    void list_sortsByEffectiveFromAscendingOrDescending() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("SortRate");
        MinimumWageRateResponse earlier = minimumWageRateService.create(
                rate(stateId, categoryId, "400.00", today().plusDays(10)));
        MinimumWageRateResponse later = minimumWageRateService.create(
                rate(stateId, categoryId, "420.00", today().plusDays(40)));

        var ascending = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                PageRequest.of(0, 100, Sort.by("effectiveFrom").ascending())).content();
        assertThat(ascending).extracting(MinimumWageRateResponse::id).containsExactly(earlier.id(), later.id());

        var descending = minimumWageRateService.list(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                PageRequest.of(0, 100, Sort.by("effectiveFrom").descending())).content();
        assertThat(descending).extracting(MinimumWageRateResponse::id).containsExactly(later.id(), earlier.id());
    }

    @Test
    void list_rejectsAnUnsortableField() {
        assertThatThrownBy(() -> minimumWageRateService.list(new MinimumWageRateSearchCriteria(null, null, null),
                PageRequest.of(0, 10, Sort.by("someUnknownField"))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("someUnknownField");
    }

    @Test
    void listCurrent_onePairWithThreeVersions_returnsExactlyOneRow_theVersionInForceAsOfTheGivenDate() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("CurrentListingSingle");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(10)));
        MinimumWageRateResponse current = minimumWageRateService.create(
                rate(stateId, categoryId, "460.00", today().plusDays(40)));
        minimumWageRateService.create(rate(stateId, categoryId, "500.00", today().plusDays(70)));

        var page = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                today().plusDays(50), PageRequest.of(0, 100));

        assertThat(page.content()).extracting(MinimumWageRateResponse::id).containsExactly(current.id());
        assertThat(page.content().get(0).minDailyRate()).isEqualByComparingTo("460.00");
    }

    @Test
    void listCurrent_withDifferentAsOfDates_resolvesDifferentVersions() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("CurrentListingAsOf");
        MinimumWageRateResponse early = minimumWageRateService.create(
                rate(stateId, categoryId, "400.00", today().plusDays(10)));
        MinimumWageRateResponse later = minimumWageRateService.create(
                rate(stateId, categoryId, "460.00", today().plusDays(40)));

        var beforeTheSecond = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                today().plusDays(20), PageRequest.of(0, 100));
        assertThat(beforeTheSecond.content()).extracting(MinimumWageRateResponse::id).containsExactly(early.id());

        var afterTheSecond = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                today().plusDays(60), PageRequest.of(0, 100));
        assertThat(afterTheSecond.content()).extracting(MinimumWageRateResponse::id).containsExactly(later.id());
    }

    @Test
    void listCurrent_groupsByTheFullStateAndSkillCategoryPair_notByEitherColumnAlone() {
        UUID rajasthan = rajasthanId();
        UUID maharashtra = stateIdByCode("MH");
        UUID categoryA = createSkillCategory("CurrentGroupingA");
        UUID categoryB = createSkillCategory("CurrentGroupingB");
        LocalDate from = today().plusDays(10);
        LocalDate asOf = today().plusDays(15);
        // Same state, different category.
        MinimumWageRateResponse pairRajasthanA = minimumWageRateService.create(rate(rajasthan, categoryA, "400.00", from));
        MinimumWageRateResponse pairRajasthanB = minimumWageRateService.create(rate(rajasthan, categoryB, "410.00", from));
        // Different state, same category as A - must be its own group, not merged with pairRajasthanA.
        MinimumWageRateResponse pairMaharashtraA = minimumWageRateService.create(rate(maharashtra, categoryA, "420.00", from));

        var page = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(Set.of(rajasthan, maharashtra), Set.of(categoryA, categoryB), null),
                asOf, PageRequest.of(0, 100));

        assertThat(page.content()).extracting(MinimumWageRateResponse::id)
                .containsExactlyInAnyOrder(pairRajasthanA.id(), pairRajasthanB.id(), pairMaharashtraA.id());
    }

    @Test
    void listCurrent_pairWithNoActiveRowAsOfTheDate_isSimplyAbsent_notAnError() {
        UUID stateId = rajasthanId();
        UUID categoryId = createSkillCategory("CurrentListingFutureOnly");
        minimumWageRateService.create(rate(stateId, categoryId, "400.00", today().plusDays(40)));

        var page = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(null, Set.of(categoryId), null),
                today().plusDays(10), PageRequest.of(0, 100));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
    }

    @Test
    void listCurrent_respectsStateAndSkillCategoryFilters() {
        UUID rajasthan = rajasthanId();
        UUID maharashtra = stateIdByCode("MH");
        UUID categoryId = createSkillCategory("CurrentListingFiltered");
        LocalDate from = today().plusDays(10);
        MinimumWageRateResponse rajasthanRate = minimumWageRateService.create(rate(rajasthan, categoryId, "400.00", from));
        minimumWageRateService.create(rate(maharashtra, categoryId, "420.00", from));

        var filtered = minimumWageRateService.listCurrent(
                new MinimumWageRateSearchCriteria(Set.of(rajasthan), Set.of(categoryId), null), today().plusDays(20),
                PageRequest.of(0, 100));

        assertThat(filtered.content()).extracting(MinimumWageRateResponse::id).containsExactly(rajasthanRate.id());
    }

    @Test
    void listCurrent_rejectsStatusAsASortField_unlikeTheFullHistoryList() {
        assertThatThrownBy(() -> minimumWageRateService.listCurrent(new MinimumWageRateSearchCriteria(null, null, null),
                today(), PageRequest.of(0, 10, Sort.by("status"))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("status");
    }

    @Test
    void filterOptions_returnsOnlyStatesAndSkillCategoriesActuallyReferencedByARate() {
        UUID rajasthan = rajasthanId();
        UUID categoryId = createSkillCategory("FilterOptionsTarget");
        minimumWageRateService.create(rate(rajasthan, categoryId, "400.00", today().plusDays(10)));

        var options = minimumWageRateService.filterOptions();

        assertThat(options.states()).extracting(s -> s.id()).contains(rajasthan);
        assertThat(options.skillCategories()).extracting(c -> c.id()).contains(categoryId);
        // A skill category created but never used on any rate must NOT appear - proves this is scoped
        // to actual usage, not just "every skill category that exists".
        UUID unusedCategoryId = createSkillCategory("NeverUsedOnAnyRate");
        var optionsAfter = minimumWageRateService.filterOptions();
        assertThat(optionsAfter.skillCategories()).extracting(c -> c.id()).doesNotContain(unusedCategoryId);
    }
}
