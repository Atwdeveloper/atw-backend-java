package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.RuleProblemResponse;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.PIECE_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The draft lifecycle (#5 start, #6 copy, #13 activation check, #14 activate, #15 discard) against the V69 seeds in
 * {@code atw_test}, through the real, Spring-proxied controller under a simulated Super Admin. {@code @Transactional}:
 * every test rolls back, so each starts from the seeds.
 *
 * <p><b>Revisions after a refused write.</b> {@link DraftGuard} bumps the revision before it checks for a draft, and
 * a refusal inside this one test transaction can't roll that statement back the way a real request's transaction
 * would. So after a refused write the tests read the revision again instead of assuming it.</p>
 *
 * <p>Component edits (#7-#12) arrive in part 2; until then a test that needs a different draft writes it with
 * {@link PayStructureVersionWriter} directly, inside this transaction.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureDraftIntegrationTest {

    private static final String OT_WARNING = "Overtime lower limit 1× is below the legal minimum 2×. Allowed, but "
            + "companies will see a warning (§2.5).";

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayComponentRepository identities;
    @Autowired
    private PayStructureLoader loader;
    @Autowired
    private PayStructureVersionWriter writer;
    @Autowired
    private PayrollSettingRepository settingRows;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private Clock clock;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private UUID superAdmin;
    private ActorRef superAdminRef;

    @BeforeEach
    void createSuperAdmin() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        superAdmin = adminUsers.save(new AdminUser("pay-structure-draft-" + unique,
                "pay-structure-draft-" + unique + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
        superAdminRef = new ActorRef(superAdmin, "Setup Actor", ActorType.ADMIN);
    }

    // ================================================================================================== helpers

    /** Like {@code StatutoryAuthorizationIntegrationTest.actingAs}: a JWT with these claims in the SecurityContext. */
    private <T> T actingAs(UUID adminId, boolean isSuperAdmin, List<String> authorities, Supplier<T> action) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", adminId.toString())
                .claim("super_admin", isSuperAdmin)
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
        return actingAs(superAdmin, true, List.of("SUPER_ADMIN"), action);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private PayStructureSummaryResponse structure(PayStructureType type) {
        return asSuperAdmin(() -> controller.list().data()).stream().filter(s -> s.vacancyType() == type).findFirst()
                .orElseThrow();
    }

    /** The structure's revision now, read from the database (see the class Javadoc). */
    private long revision(UUID structureId) {
        return structures.findById(structureId).orElseThrow().revision();
    }

    private PayStructureDraftResponse start(UUID structureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.startDraft(structureId, new PayStructureRevisionRequest(revision)).data());
    }

    private PayStructureDraftResponse copy(UUID structureId, UUID sourceId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.copyFrom(structureId, sourceId, new PayStructureRevisionRequest(revision))
                .data());
    }

    private PayStructureActivationCheckResponse check(UUID structureId, LocalDate date) {
        return asSuperAdmin(() -> controller.activationCheck(structureId, new PayStructureActivationCheckRequest(date))
                .data());
    }

    /**
     * Design D3 guard (review T1): the check must not mark the shared transaction rollback-only. In a real request that
     * mark turns the 200 into a 500 at commit (the commit-0309b4b trap: a lookup exception caught inside another
     * {@code @Transactional} bean). Inside this test's one transaction the commit can't fail, so read the mark itself.
     * Call it before any refused Activate, which marks the transaction legitimately.
     */
    private void assertTheTransactionIsStillClean() {
        assertThat(new TransactionTemplate(transactionManager).execute(TransactionStatus::isRollbackOnly))
                .as("the activation check must not mark the transaction rollback-only (D3: 500 at commit)").isFalse();
    }

    private PayStructureDraftResponse activate(UUID structureId, LocalDate date, String note) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.activate(structureId, new PayStructureActivateRequest(date, note,
                revision)).data());
    }

    private PayStructureSummaryResponse discard(UUID structureId, long revision) {
        return asSuperAdmin(() -> controller.discard(structureId, revision).data());
    }

    private static <T extends ApplicationException> T refused(Class<T> type, Runnable call) {
        T ex = catchThrowableOfType(type, call::run);
        assertThat(ex).as("expected %s", type.getSimpleName()).isNotNull();
        return ex;
    }

    private void refusedAsSuperAdmin(Class<? extends ApplicationException> type, String message, Runnable call) {
        asSuperAdmin(() -> {
            ApplicationException ex = refused(type, call);
            assertThat(ex).hasMessage(message);
            return null;
        });
    }

    private static List<PayStructureVersionResponse.Component> components(PayStructureVersionResponse v) {
        return v.sections().stream().flatMap(s -> s.components().stream()).toList();
    }

    private static PayStructureVersionResponse.Component component(PayStructureVersionResponse v, ComponentKind kind) {
        return components(v).stream().filter(c -> c.kind() == kind).findFirst().orElseThrow();
    }

    private static List<Integer> sectionSizes(PayStructureVersionResponse v) {
        return v.sections().stream().map(s -> s.components().size()).toList();
    }

    private Set<UUID> identityIds(UUID structureId) {
        return identities.findByPayStructureId(structureId).stream().map(PayComponent::getId)
                .collect(Collectors.toSet());
    }

    /** Takes away the value in force today (only a test can: the API cancels future changes only). */
    private void retract(PayrollSettingKey key) {
        PayrollSetting row = settingRows.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                key, PayrollSettingStatus.ACTIVE, today()).orElseThrow();
        row.cancel();
        settingRows.saveAndFlush(row);
    }

    /** The A1 list of a fresh draft (rules §5, mockup): 11 lines with the Overtime warning, 10 on Piece Rate. */
    private static List<String> a1(PayStructureType type, LocalDate date) {
        boolean salary = type == SALARY;
        List<String> lines = new ArrayList<>(List.of(
                "Basic Pay is there (built in, always active)",
                "Balance of Pay Rate is there (Conveyance Allowance): last, active, no method",
                "Each built-in appears once",
                "Every method is allowed where it sits (inside the rate: % only)",
                "Every “Of which components?” list uses only components worked out before it",
                salary ? "Inside the pay rate uses 75% (100% or less); the balance gets 25%"
                        : "Inside the pay rate uses 81.665% (100% or less); the balance gets 18.335%",
                "No line below 0 at sample pay rates (minimum wage, 1.5×, 3×)",
                "Bonus limits respect the legal minimum (8.33%)"));
        if (type != PIECE_RATE) {
            lines.add(OT_WARNING);
        }
        lines.add("Names are unique");
        lines.add("Effective date " + PayText.date(date) + " is not in the past");
        return lines;
    }

    /**
     * Daily v2 = the seed plus "Shift Allowance" (10% of Pay Rate, before the balance) and Overtime Pay in the Bonus
     * base, activated from {@code from}. Written with the writer (part 2 adds the component endpoints).
     */
    private UUID activateDailyV2(LocalDate from) {
        UUID dailyId = structure(DAILY).id();
        UUID draftId = start(dailyId).draft().versionId();
        PayStructureSpec spec = loader.loadSpec(draftId, DAILY);
        UUID shift = writer.createIdentity(dailyId, ALLOWANCE);
        ComponentSpec bonus = spec.builtIn(STATUTORY_BONUS).orElseThrow();
        Set<UUID> bonusBase = new LinkedHashSet<>(List.of(spec.builtIn(BASIC_PAY).orElseThrow().componentId(),
                spec.builtIn(OVERTIME_PAY).orElseThrow().componentId(),
                spec.builtIn(WEEK_OFF_WORK_PAY).orElseThrow().componentId(),
                spec.builtIn(FESTIVAL_PAY).orElseThrow().componentId()));
        PayStructureSpec changed = spec
                .withComponent(spec.builtIn(BALANCE_OF_PAY_RATE).orElseThrow().withDisplayOrder(4))
                .withComponent(new ComponentSpec(shift, ALLOWANCE, "Shift Allowance", "Shift", true, 3,
                        CalculationMethod.PCT_OF_PAY_RATE, new BigDecimal("10.0000"), true, null, null, false, Set.of(),
                        Set.of(), false, null, null))
                .withComponent(bonus.withBaseComponentIds(bonusBase));
        writer.replaceContent(dailyId, draftId, changed);
        PayStructureDraftResponse activated = activate(dailyId, from, "Shift Allowance; overtime in the Bonus base");
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        return dailyId;
    }

    // ================================================================================================== #5 start

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void start_makesV2_aCopyOfV1_withTheSameIdentitiesAndSettings(PayStructureType type) {
        PayStructureSummaryResponse s = structure(type);

        PayStructureDraftResponse res = start(s.id());

        assertThat(res.message()).isEqualTo("Draft v2 started as a copy of v1.");
        assertThat(res.warnings()).isEmpty();
        assertThat(res.componentId()).isNull();
        PayStructureVersionResponse draft = res.draft();
        assertThat(draft.versionNo()).isEqualTo(2);
        assertThat(draft.state()).isEqualTo(PayStructureVersionState.DRAFT);
        assertThat(draft.effectiveFrom()).isNull();
        assertThat(draft.note()).isNull();
        assertThat(draft.revision()).isEqualTo(s.revision() + 1).isEqualTo(revision(s.id()));
        assertThat(draft.checks().blocks()).isEmpty();
        assertThat(draft.checks().warnings()).isEmpty();
        assertThat(components(draft)).allSatisfy(c -> {
            assertThat(c.draftChange()).as("nothing changed yet").isNull();
            assertThat(c.canDelete()).as("built-ins, and HRA is in an activated version").isFalse();
        });
        assertThat(loader.loadSpec(draft.versionId(), type)).isEqualTo(loader.loadSpec(s.inForce().versionId(), type));
        assertThat(identityIds(s.id())).as("no identity created").hasSize(components(draft).size());
    }

    @Test
    void start_whenADraftExists_is409() {
        UUID dailyId = structure(DAILY).id();
        PayStructureDraftResponse first = start(dailyId);
        long revision = revision(dailyId);

        refusedAsSuperAdmin(ConflictException.class,
                "This Pay Structure already has a draft. Open it, or discard it first.",
                () -> controller.startDraft(dailyId, new PayStructureRevisionRequest(revision)));

        List<PayStructureVersionSummaryResponse> versions = asSuperAdmin(() -> controller.versions(dailyId).data());
        assertThat(versions).extracting(PayStructureVersionSummaryResponse::versionId)
                .containsExactly(first.draft().versionId(), structure(DAILY).inForce().versionId());
    }

    @Test
    void aStaleRevision_is409_andChangesNothing() {
        PayStructureSummaryResponse daily = structure(DAILY);

        refusedAsSuperAdmin(ConflictException.class,
                "Someone else changed this draft just now. Reload it and try again.",
                () -> controller.startDraft(daily.id(), new PayStructureRevisionRequest(daily.revision() + 7)));

        assertThat(revision(daily.id())).isEqualTo(daily.revision());
        assertThat(structure(DAILY).draft()).isNull();
    }

    @Test
    void aPageFromADiscardedDraft_is409() {
        UUID dailyId = structure(DAILY).id();
        long pageRevision = start(dailyId).draft().revision();
        discard(dailyId, pageRevision);

        refusedAsSuperAdmin(ConflictException.class,
                "Someone else changed this draft just now. Reload it and try again.",
                () -> controller.discard(dailyId, pageRevision));
        refusedAsSuperAdmin(ConflictException.class,
                "Someone else changed this draft just now. Reload it and try again.",
                () -> controller.startDraft(dailyId, new PayStructureRevisionRequest(pageRevision)));
    }

    // ================================================================================================== #15 discard

    @Test
    void discard_deletesTheDraft_returnsTheListRow_andFreesTheNumber() {
        UUID dailyId = structure(DAILY).id();
        Set<UUID> identitiesBefore = identityIds(dailyId);
        PayStructureDraftResponse started = start(dailyId);

        PayStructureSummaryResponse row = discard(dailyId, started.draft().revision());

        assertThat(row.message()).isEqualTo("Draft discarded.");
        assertThat(row.draft()).isNull();
        assertThat(row.revision()).isEqualTo(started.draft().revision() + 1).isEqualTo(revision(dailyId));
        assertThat(row.lastChangedBy()).isEqualTo(superAdminRef);
        assertThat(row.inForce().versionNo()).isEqualTo(1);
        assertThat(asSuperAdmin(() -> controller.versions(dailyId).data())).hasSize(1);
        assertThat(identityIds(dailyId)).isEqualTo(identitiesBefore);

        PayStructureDraftResponse again = start(dailyId);
        assertThat(again.draft().versionNo()).as("the number is free again").isEqualTo(2);
        assertThat(again.message()).isEqualTo("Draft v2 started as a copy of v1.");
    }

    @Test
    void discard_withoutADraft_is404() {
        PayStructureSummaryResponse daily = structure(DAILY);

        refusedAsSuperAdmin(ResourceNotFoundException.class, "This Pay Structure has no draft. Start one first.",
                () -> controller.discard(daily.id(), daily.revision()));
    }

    @Test
    void discard_deletesTheIdentitiesCreatedOnlyInTheDraft() {
        UUID dailyId = structure(DAILY).id();
        Set<UUID> identitiesBefore = identityIds(dailyId);
        UUID draftId = start(dailyId).draft().versionId();
        PayStructureSpec spec = loader.loadSpec(draftId, DAILY);
        UUID shift = writer.createIdentity(dailyId, ALLOWANCE);
        writer.replaceContent(dailyId, draftId, spec
                .withComponent(spec.builtIn(BALANCE_OF_PAY_RATE).orElseThrow().withDisplayOrder(4))
                .withComponent(new ComponentSpec(shift, ALLOWANCE, "Shift Allowance", "Shift", true, 3,
                        CalculationMethod.PCT_OF_PAY_RATE, new BigDecimal("10"), true, null, null, false, Set.of(),
                        Set.of(), false, null, null)));
        assertThat(identityIds(dailyId)).contains(shift);

        discard(dailyId, revision(dailyId));

        assertThat(identityIds(dailyId)).isEqualTo(identitiesBefore);
    }

    // ================================================================================================== #13 check

    @ParameterizedTest
    @EnumSource(PayStructureType.class)
    void activationCheck_ofAFreshDraft_isTheA1List(PayStructureType type) {
        UUID id = structure(type).id();
        start(id);
        LocalDate tomorrow = today().plusDays(1);

        PayStructureActivationCheckResponse res = check(id, tomorrow);

        assertThat(res.items()).extracting(PayStructureActivationCheckResponse.Item::text)
                .containsExactlyElementsOf(a1(type, tomorrow));
        assertThat(res.items()).hasSize(type == PIECE_RATE ? 10 : 11);
        assertThat(res.canActivate()).isTrue();
        assertThat(res.blockCount()).isZero();
        assertThat(res.warnCount()).isEqualTo(type == PIECE_RATE ? 0 : 1);
        assertThat(res.revision()).isEqualTo(revision(id));
        if (type != PIECE_RATE) {
            assertThat(res.items().get(8).status()).isEqualTo(ActivationItem.Status.WARN);
            assertThat(res.items().get(8).code()).isEqualTo(RuleCodes.OT_BELOW_MIN);
            assertThat(res.items().get(8).componentIds()).hasSize(1);
        }
        assertThat(res.items()).filteredOn(i -> i.status() == ActivationItem.Status.OK)
                .allSatisfy(i -> assertThat(i.code()).isNull());
    }

    @Test
    void activationCheck_withoutADate_blocksOnTheDate_andWithoutADraft_is404() {
        UUID dailyId = structure(DAILY).id();
        refusedAsSuperAdmin(ResourceNotFoundException.class, "This Pay Structure has no draft. Start one first.",
                () -> controller.activationCheck(dailyId, new PayStructureActivationCheckRequest(null)));

        start(dailyId);
        PayStructureActivationCheckResponse res = check(dailyId, null);

        assertThat(res.canActivate()).isFalse();
        assertThat(res.items()).filteredOn(i -> i.status() == ActivationItem.Status.BLOCK)
                .extracting(PayStructureActivationCheckResponse.Item::code, PayStructureActivationCheckResponse.Item::text)
                .containsExactly(tuple(RuleCodes.DATE_PAST, "Effective date must be today or later"));
    }

    // ================================================================================================== #14 activate

    @Test
    void activate_makesTheDraftActive_fromTheDate_byTheAdmin_withTheNote() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        LocalDate tomorrow = today().plusDays(1);
        long before = revision(dailyId);

        PayStructureDraftResponse res = activate(dailyId, tomorrow, "  Night Allowance review  ");

        PayStructureVersionResponse v = res.draft();
        assertThat(v.versionNo()).isEqualTo(2);
        assertThat(v.state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(v.effectiveFrom()).isEqualTo(tomorrow);
        assertThat(v.activatedBy()).isEqualTo(superAdminRef);
        assertThat(v.activatedAt()).isNotNull();
        assertThat(v.note()).isEqualTo("Night Allowance review");
        assertThat(v.upcoming()).isTrue();
        assertThat(v.inForce()).isFalse();
        assertThat(v.checks()).isNull();
        assertThat(v.revision()).as("Activate bumps the revision too (D16)").isEqualTo(before + 1)
                .isEqualTo(revision(dailyId));
        assertThat(res.message()).isEqualTo("Daily v2 activated from " + PayText.date(tomorrow) + ". Running "
                + "vacancies keep their version. Use Move to a newer version on a vacancy's pay terms to move them.");
        assertThat(res.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::severity,
                RuleProblemResponse::message).containsExactly(tuple(RuleCodes.OT_BELOW_MIN, RuleProblem.Severity.WARN,
                OT_WARNING));
        assertThat(res.warnings().get(0).componentId()).isEqualTo(component(v, OVERTIME_PAY).componentId());

        PayStructureSummaryResponse row = structure(DAILY);
        assertThat(row.draft()).isNull();
        assertThat(row.inForce().versionNo()).as("v1 until tomorrow").isEqualTo(1);
        assertThat(row.upcoming()).extracting(PayStructureSummaryResponse.VersionRef::versionNo,
                PayStructureSummaryResponse.VersionRef::effectiveFrom).containsExactly(tuple(2, tomorrow));
        assertThat(asSuperAdmin(() -> controller.versions(dailyId).data())).first().satisfies(h -> {
            assertThat(h.state()).isEqualTo(PayStructureVersionState.ACTIVE);
            assertThat(h.upcoming()).isTrue();
            assertThat(h.activatedBy()).isEqualTo(superAdminRef);
        });
        // The next draft copies the newest activated version, even though it starts tomorrow.
        assertThat(start(dailyId).message()).isEqualTo("Draft v3 started as a copy of v2.");
    }

    @Test
    void activate_refusesAPastDate_andADateNotAfterTheLatestActivatedVersion() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);

        BusinessRuleException past = asSuperAdmin(() -> refused(BusinessRuleException.class,
                () -> activate(dailyId, today().minusDays(1), null)));
        assertThat(past).hasMessage("Effective date must be today or later");
        assertThat(past.getStatus().value()).isEqualTo(422);
        assertThat(past.getFieldErrors()).containsExactly(
                new ApiError.FieldError(null, "Effective date must be today or later"));

        LocalDate v2Date = today().plusDays(5);
        activate(dailyId, v2Date, null);
        start(dailyId);
        String notAfter = "Effective date must be after " + PayText.date(v2Date) + ", when v2 starts.";
        for (LocalDate date : List.of(v2Date, today().plusDays(3))) {
            BusinessRuleException ex = asSuperAdmin(() -> refused(BusinessRuleException.class,
                    () -> activate(dailyId, date, null)));
            assertThat(ex).hasMessage(notAfter);
            assertThat(check(dailyId, date).items()).filteredOn(i -> i.status() == ActivationItem.Status.BLOCK)
                    .extracting(PayStructureActivationCheckResponse.Item::code,
                            PayStructureActivationCheckResponse.Item::text)
                    .containsExactly(tuple(RuleCodes.DATE_NOT_AFTER_LATEST, notAfter));
        }

        PayStructureDraftResponse v3 = activate(dailyId, v2Date.plusDays(1), null);
        assertThat(v3.draft().versionNo()).isEqualTo(3);
        assertThat(v3.draft().effectiveFrom()).isEqualTo(v2Date.plusDays(1));
    }

    @Test
    void activate_withoutADraft_is404() {
        PayStructureSummaryResponse daily = structure(DAILY);

        refusedAsSuperAdmin(ResourceNotFoundException.class, "This Pay Structure has no draft. Start one first.",
                () -> controller.activate(daily.id(), new PayStructureActivateRequest(today().plusDays(1), null,
                        daily.revision())));
    }

    @Test
    void aRetractedElFloor_isALegalLimitMissingBlock_200OnTheCheck_422OnActivate() {
        retract(PayrollSettingKey.STATUTORY_MIN_EL_DAYS_SALARY);
        UUID salaryId = structure(SALARY).id();
        start(salaryId);
        LocalDate tomorrow = today().plusDays(1);
        String missing = "The legal limit “EL floor (Salary)” has no value on " + PayText.date(tomorrow) + ".";

        PayStructureActivationCheckResponse res = check(salaryId, tomorrow);

        assertTheTransactionIsStillClean();
        assertThat(res.canActivate()).isFalse();
        assertThat(res.items()).filteredOn(i -> i.status() == ActivationItem.Status.BLOCK)
                .extracting(PayStructureActivationCheckResponse.Item::code, PayStructureActivationCheckResponse.Item::text)
                .containsExactly(tuple(RuleCodes.LEGAL_LIMIT_MISSING, missing));
        BusinessRuleException ex = asSuperAdmin(() -> refused(BusinessRuleException.class,
                () -> activate(salaryId, tomorrow, null)));
        assertThat(ex).hasMessage(missing);
        assertThat(ex.getStatus().value()).isEqualTo(422);

        // Two blocks at once: the fixed summary, every block as a field error.
        BusinessRuleException two = asSuperAdmin(() -> refused(BusinessRuleException.class,
                () -> activate(salaryId, today().minusDays(1), null)));
        assertThat(two).hasMessage("The change has 2 problems. Fix them and try again.");
        assertThat(two.getFieldErrors()).extracting(ApiError.FieldError::message).containsExactly(
                "The legal limit “EL floor (Salary)” has no value on " + PayText.date(today().minusDays(1)) + ".",
                "Effective date must be today or later");
    }

    @Test
    void retractedNormalWorkingDayHours_isASettingMissingBlock_200OnTheCheck_422OnActivate() {
        retract(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS);
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        LocalDate tomorrow = today().plusDays(1);
        String missing = "No value for “Normal working-day hours” on " + PayText.date(tomorrow) + ".";

        PayStructureActivationCheckResponse res = check(dailyId, tomorrow);

        assertTheTransactionIsStillClean();
        assertThat(res.canActivate()).isFalse();
        assertThat(res.items()).filteredOn(i -> i.status() == ActivationItem.Status.BLOCK)
                .extracting(PayStructureActivationCheckResponse.Item::code, PayStructureActivationCheckResponse.Item::text)
                .containsExactly(tuple(RuleCodes.SETTING_MISSING, missing));
        assertThat(res.items()).noneMatch(i -> i.text().contains("sample pay rates"));

        // No date chosen yet (review S1): the values are read as of today, and the text names today, not "—".
        assertThat(check(dailyId, null).items()).filteredOn(i -> i.status() == ActivationItem.Status.BLOCK)
                .extracting(PayStructureActivationCheckResponse.Item::code, PayStructureActivationCheckResponse.Item::text)
                .containsExactly(
                        tuple(RuleCodes.SETTING_MISSING, "No value for “Normal working-day hours” on "
                                + PayText.date(today()) + "."),
                        tuple(RuleCodes.DATE_PAST, "Effective date must be today or later"));
        assertTheTransactionIsStillClean();
        BusinessRuleException ex = asSuperAdmin(() -> refused(BusinessRuleException.class,
                () -> activate(dailyId, tomorrow, null)));
        assertThat(ex).hasMessage(missing);
        assertThat(ex.getStatus().value()).isEqualTo(422);
    }

    // ================================================================================================== #6 copy

    @Test
    void copy_dailyIntoPieceRate_createsTheDraft_withoutOvertime_keepingPieceRatesIdentities() {
        PayStructureSummaryResponse piece = structure(PIECE_RATE);
        UUID dailyId = structure(DAILY).id();
        Set<UUID> pieceIdentities = identityIds(piece.id());
        PayStructureVersionResponse pieceV1 = asSuperAdmin(() -> controller.version(piece.id(),
                piece.inForce().versionId()).data());

        PayStructureDraftResponse res = copy(piece.id(), dailyId);

        PayStructureVersionResponse draft = res.draft();
        assertThat(draft.versionNo()).as("no draft existed: one is created").isEqualTo(2);
        assertThat(draft.state()).isEqualTo(PayStructureVersionState.DRAFT);
        assertThat(draft.note()).isEqualTo("Copied from Daily");
        assertThat(res.message()).isEqualTo("Copied Daily into the Piece Rate draft. Review it, then Activate.");
        assertThat(res.warnings()).isEmpty();
        assertThat(draft.checks()).isNotNull();
        assertThat(draft.checks().blocks()).isEmpty();
        assertThat(components(draft)).noneMatch(c -> c.kind() == OVERTIME_PAY);
        assertThat(sectionSizes(draft)).containsExactly(3, 2, 4);
        // Built-ins keep Piece Rate's identity; House Rent Allowance is matched by name. Nothing new, nothing foreign.
        assertThat(components(draft)).extracting(PayStructureVersionResponse.Component::componentId)
                .containsExactlyInAnyOrderElementsOf(components(pieceV1).stream()
                        .map(PayStructureVersionResponse.Component::componentId).toList());
        assertThat(identityIds(piece.id())).isEqualTo(pieceIdentities);
        assertThat(components(draft)).flatExtracting(PayStructureVersionResponse.Component::baseComponents)
                .extracting(PayStructureVersionResponse.BaseRef::componentId).allMatch(pieceIdentities::contains);
        assertThat(loader.loadSpec(draft.versionId(), PIECE_RATE))
                .as("Daily v1 and Piece Rate v1 have the same settings").isEqualTo(
                        loader.loadSpec(piece.inForce().versionId(), PIECE_RATE));
    }

    @Test
    void copy_intoAnExistingDraft_replacesItsContent_andActivateKeepsTheCopyNote() {
        UUID pieceId = structure(PIECE_RATE).id();
        UUID dailyId = activateDailyV2(today().plusDays(1));
        PayStructureDraftResponse started = start(pieceId);

        PayStructureDraftResponse res = copy(pieceId, dailyId);

        assertThat(res.draft().versionId()).isEqualTo(started.draft().versionId());
        assertThat(res.draft().versionNo()).isEqualTo(2);
        assertThat(res.draft().note()).isEqualTo("Copied from Daily");
        assertThat(res.draft().revision()).isEqualTo(started.draft().revision() + 1);
        assertThat(components(res.draft())).filteredOn(c -> c.name().equals("Shift Allowance")).singleElement()
                .satisfies(c -> assertThat(c.draftChange()).isEqualTo(PayStructureVersionView.DraftChange.NEW));
        assertThat(component(res.draft(), ALLOWANCE).name()).isEqualTo("House Rent Allowance");
        assertThat(component(res.draft(), ALLOWANCE).draftChange()).as("matched by name, same settings").isNull();

        PayStructureDraftResponse activated = activate(pieceId, today().plusDays(2), "   ");
        assertThat(activated.draft().note()).as("a blank note keeps the draft's").isEqualTo("Copied from Daily");
    }

    @Test
    void copy_dropsABaseItemThatHasNoPlaceInTheTarget_andSaysSo() {
        UUID dailyId = activateDailyV2(today().plusDays(1));
        UUID pieceId = structure(PIECE_RATE).id();
        Set<UUID> dailyIdentities = identityIds(dailyId);
        UUID dailyOvertime = loader.loadSpec(loader.latestActiveByNumber(dailyId).orElseThrow().getId(), DAILY)
                .builtIn(OVERTIME_PAY).orElseThrow().componentId();

        PayStructureDraftResponse res = copy(pieceId, dailyId);

        PayStructureVersionResponse draft = res.draft();
        UUID pieceBonus = component(draft, STATUTORY_BONUS).componentId();
        assertThat(res.warnings()).singleElement().satisfies(w -> {
            assertThat(w.code()).isEqualTo(RuleCodes.BASE_OTHER_STRUCTURE);
            assertThat(w.severity()).isEqualTo(RuleProblem.Severity.WARN);
            assertThat(w.componentId()).isEqualTo(pieceBonus);
            assertThat(w.field()).isEqualTo("baseComponentIds");
            assertThat(w.detailId()).isEqualTo(dailyOvertime);
            assertThat(w.message())
                    .isEqualTo("Bonus: Overtime Pay is not copied into Piece Rate, so it was removed from its base.");
        });
        assertThat(component(draft, STATUTORY_BONUS).baseComponents()).extracting(PayStructureVersionResponse.BaseRef::name)
                .containsExactly("Basic Pay", "Week-off Work Pay", "Festival Pay");
        assertThat(sectionSizes(draft)).containsExactly(4, 2, 4);
        assertThat(draft.checks()).isNotNull();
        // Cross-check C4a: nothing in the Piece Rate draft points at a Daily identity.
        Set<UUID> pieceIdentities = identityIds(pieceId);
        assertThat(components(draft)).extracting(PayStructureVersionResponse.Component::componentId)
                .allMatch(pieceIdentities::contains).noneMatch(dailyIdentities::contains);
        assertThat(components(draft)).flatExtracting(PayStructureVersionResponse.Component::baseComponents)
                .extracting(PayStructureVersionResponse.BaseRef::componentId)
                .allMatch(pieceIdentities::contains).noneMatch(dailyIdentities::contains);
    }

    @Test
    void f18_copyUsesTheNewestActivatedVersion_evenWhenItStartsInTheFuture() {
        UUID dailyId = activateDailyV2(today().plusDays(1));
        PayStructureSummaryResponse hourly = structure(HOURLY);
        assertThat(structure(DAILY).inForce().versionNo()).as("v1 is still in force today").isEqualTo(1);

        PayStructureDraftResponse res = copy(hourly.id(), dailyId);

        PayStructureVersionResponse draft = res.draft();
        assertThat(sectionSizes(draft)).containsExactly(4, 2, 5);
        assertThat(draft.sections().get(0).components()).extracting(PayStructureVersionResponse.Component::name)
                .containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance", "Conveyance Allowance");
        assertThat(res.warnings()).as("Hourly has Overtime Pay, so the Bonus base keeps it").isEmpty();
        assertThat(component(draft, STATUTORY_BONUS).baseComponents()).extracting(PayStructureVersionResponse.BaseRef::name)
                .containsExactly("Basic Pay", "Overtime Pay", "Week-off Work Pay", "Festival Pay");
        assertThat(res.message()).isEqualTo("Copied Daily into the Hourly draft. Review it, then Activate.");

        PayStructureVersionResponse.Component shift = draft.sections().get(0).components().get(2);
        assertThat(shift.draftChange()).isEqualTo(PayStructureVersionView.DraftChange.NEW);
        assertThat(identityIds(hourly.id())).contains(shift.componentId()).doesNotContainAnyElementsOf(identityIds(dailyId));
        assertThat(component(draft, BASIC_PAY).draftChange()).as("same settings, Hourly's own identity").isNull();
        assertThat(component(draft, STATUTORY_BONUS).draftChange()).isEqualTo(PayStructureVersionView.DraftChange.CHANGED);
    }

    @Test
    void copy_fromTheSameStructure_is422_beforeAnythingChanges() {
        PayStructureSummaryResponse daily = structure(DAILY);

        refusedAsSuperAdmin(BusinessRuleException.class, "Pick another vacancy type to copy from.",
                () -> controller.copyFrom(daily.id(), daily.id(), new PayStructureRevisionRequest(daily.revision())));

        assertThat(revision(daily.id())).isEqualTo(daily.revision());
    }

    @Test
    void copy_fromAnUnknownStructure_is404() {
        PayStructureSummaryResponse daily = structure(DAILY);

        refusedAsSuperAdmin(ResourceNotFoundException.class, "Pay Structure not found.",
                () -> controller.copyFrom(daily.id(), UUID.randomUUID(),
                        new PayStructureRevisionRequest(daily.revision())));
    }

    // ================================================================================================== authorization

    @Test
    void readsNeedSetupView_andEveryDraftWriteAndTheCheckNeedSuperAdmin() {
        PayStructureSummaryResponse daily = structure(DAILY);
        UUID viewer = UUID.randomUUID();
        List<String> setupView = List.of("payroll.setup_view");
        PayStructureRevisionRequest rev = new PayStructureRevisionRequest(daily.revision());

        actingAs(viewer, false, setupView, () -> {
            assertThat(controller.list().data()).hasSize(4);
            assertThat(controller.formRules(DAILY).data().structureId()).isEqualTo(daily.id());
            assertThat(controller.versions(daily.id()).data()).hasSize(1);
            assertThat(controller.version(daily.id(), daily.inForce().versionId()).data().versionNo()).isEqualTo(1);
            assertThatThrownBy(() -> controller.startDraft(daily.id(), rev)).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.copyFrom(daily.id(), UUID.randomUUID(), rev))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.activationCheck(daily.id(),
                    new PayStructureActivationCheckRequest(null))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.activate(daily.id(),
                    new PayStructureActivateRequest(today().plusDays(1), null, daily.revision())))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.discard(daily.id(), daily.revision()))
                    .isInstanceOf(AccessDeniedException.class);
            return null;
        });
        actingAs(viewer, false, List.of(), () -> {
            assertThatThrownBy(() -> controller.list()).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.formRules(DAILY)).isInstanceOf(AccessDeniedException.class);
            return null;
        });
        assertThat(revision(daily.id())).isEqualTo(daily.revision());
    }
}
