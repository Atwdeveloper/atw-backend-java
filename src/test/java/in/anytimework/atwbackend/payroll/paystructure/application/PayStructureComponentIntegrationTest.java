package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.AddPayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentValidationResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureOrderRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSwitchRowRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.RuleProblemResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.UpdatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.ValidatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayComponentRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategory;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.statutory.application.CreateStatutoryCategoryCommand;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryChangeResult;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.FLAT_AMOUNT;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_COMPONENTS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod.PCT_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BALANCE_OF_PAY_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.CANCELLATION_COMPENSATION;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.EARNED_LEAVE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.BENEFITS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.EXTRA_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PaySection.PAY_RATE_BREAKUP;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The draft's component edits (#7 add, #8 edit, #9 validate, #10 delete, #11 order, #12 switch row, #17 status)
 * against the V69 seeds in {@code atw_test}, through the real, Spring-proxied controller under a simulated Super
 * Admin. {@code @Transactional}: every test rolls back, so each starts from the seeds.
 *
 * <p><b>Revisions after a refused write.</b> {@link DraftGuard} bumps the revision before the rules run, and a 422
 * inside this one test transaction can't roll that statement back the way a real request's transaction does. So the
 * helpers always read the revision from the database just before a write instead of assuming it.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureComponentIntegrationTest {

    private static final String TWO_PROBLEMS = "The change has 2 problems. Fix them and try again.";

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayComponentRepository identities;
    @Autowired
    private PayStructureStatutoryCategoryRepository switchRows;
    @Autowired
    private StatutoryService statutoryService;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private Clock clock;

    private UUID superAdmin;
    private UUID secondAdmin;

    @BeforeEach
    void createSuperAdmins() {
        superAdmin = admin("Setup Actor");
        secondAdmin = admin("Second Actor");
    }

    // ================================================================================================== helpers

    private UUID admin(String fullName) {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        return adminUsers.save(new AdminUser("pay-structure-component-" + unique,
                "pay-structure-component-" + unique + "@example.com", passwordEncoder.encode("Whatever@123"),
                fullName, null, true, false)).getId();
    }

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

    private PayStructureVersionResponse start(UUID structureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.startDraft(structureId, new PayStructureRevisionRequest(revision)).data())
                .draft();
    }

    /** The structure's draft as GET #4 returns it now. */
    private PayStructureVersionResponse draftOf(UUID structureId) {
        UUID draftId = structure(PayStructureType.valueOf(structures.findById(structureId).orElseThrow()
                .getVacancyType().name())).draft().versionId();
        return asSuperAdmin(() -> controller.version(structureId, draftId).data());
    }

    private PayStructureDraftResponse add(UUID structureId, PaySection section, Form form) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.addComponent(structureId, form.add(section, revision)).data());
    }

    private PayStructureDraftResponse update(UUID structureId, UUID componentId, Form form) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.updateComponent(structureId, componentId, form.update(revision)).data());
    }

    private PayComponentValidationResponse validateNew(UUID structureId, PaySection section, Form form) {
        return asSuperAdmin(() -> controller.validateComponent(structureId, form.validate(null, section)).data());
    }

    private PayComponentValidationResponse validateEdit(UUID structureId, UUID componentId, Form form) {
        return asSuperAdmin(() -> controller.validateComponent(structureId, form.validate(componentId, null)).data());
    }

    private PayStructureDraftResponse delete(UUID structureId, UUID componentId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.deleteComponent(structureId, componentId, revision).data());
    }

    private PayStructureDraftResponse order(UUID structureId, UUID... allowanceIds) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.reorder(structureId,
                new PayStructureOrderRequest(Arrays.asList(allowanceIds), revision)).data());
    }

    private PayStructureDraftResponse status(UUID structureId, UUID componentId, boolean active) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.changeStatus(structureId, componentId,
                new PayComponentStatusRequest(active, revision)).data());
    }

    private PayStructureDraftResponse switchRow(UUID structureId, PayStructureSwitchRowRequest.Category... categories) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.switchCategories(structureId,
                new PayStructureSwitchRowRequest(List.of(categories), revision)).data());
    }

    private static PayStructureSwitchRowRequest.Category on(UUID categoryId) {
        return new PayStructureSwitchRowRequest.Category(categoryId, true);
    }

    private static PayStructureSwitchRowRequest.Category off(UUID categoryId) {
        return new PayStructureSwitchRowRequest.Category(categoryId, false);
    }

    /** The 422 a call gives as the Super Admin. */
    private BusinessRuleException refused(Runnable call) {
        return refused(BusinessRuleException.class, call);
    }

    private <T extends ApplicationException> T refused(Class<T> type, Runnable call) {
        return asSuperAdmin(() -> {
            T ex = catchThrowableOfType(type, call::run);
            assertThat(ex).as("expected %s", type.getSimpleName()).isNotNull();
            return ex;
        });
    }

    private static void assertOneProblem(BusinessRuleException ex, String field, String message) {
        assertThat(ex).hasMessage(message);
        assertThat(ex.getFieldErrors()).containsExactly(new ApiError.FieldError(field, message));
    }

    private static List<PayStructureVersionResponse.Component> components(PayStructureVersionResponse v) {
        return v.sections().stream().flatMap(s -> s.components().stream()).toList();
    }

    private static PayStructureVersionResponse.Component component(PayStructureVersionResponse v, ComponentKind kind) {
        return components(v).stream().filter(c -> c.kind() == kind).findFirst().orElseThrow();
    }

    private static PayStructureVersionResponse.Component named(PayStructureVersionResponse v, String name) {
        return components(v).stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    private static PayStructureVersionResponse.Section section(PayStructureVersionResponse v, PaySection code) {
        return v.sections().stream().filter(s -> s.code() == code).findFirst().orElseThrow();
    }

    private static List<String> names(PayStructureVersionResponse v, PaySection code) {
        return section(v, code).components().stream().map(PayStructureVersionResponse.Component::name).toList();
    }

    private static List<Integer> orders(PayStructureVersionResponse v, PaySection code) {
        return section(v, code).components().stream().map(PayStructureVersionResponse.Component::displayOrder)
                .toList();
    }

    private static UUID category(PayStructureVersionResponse v, String code) {
        return v.statutoryCategories().stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow()
                .statutoryCategoryId();
    }

    private Set<UUID> identityIds(UUID structureId) {
        return identities.findByPayStructureId(structureId).stream().map(PayComponent::getId)
                .collect(Collectors.toSet());
    }

    private long rowCount(String table) {
        Long count = jdbcTemplate.queryForObject("select count(*) from " + table, Long.class);
        return count == null ? 0 : count;
    }

    private static List<ApiError.FieldError> asFieldErrors(List<RuleProblemResponse> problems) {
        return problems.stream().map(p -> new ApiError.FieldError(p.field(), p.message())).toList();
    }

    /**
     * Validate and Save on the same body agree (design §8.2): Save's 422 lists exactly validate's {@code problems},
     * same fields and texts, and its message follows the one-or-many rule.
     */
    private void assertSameAsValidate(PayComponentValidationResponse validated, BusinessRuleException saved) {
        assertThat(validated.ok()).isFalse();
        assertThat(saved.getFieldErrors()).isEqualTo(asFieldErrors(validated.problems()));
        int n = validated.problems().size();
        assertThat(saved).hasMessage(n == 1 ? validated.problems().get(0).message()
                : "The change has " + n + " problems. Fix them and try again.");
    }

    /** A new category's first version: active, everyone eligible, one company row. */
    private StatutoryChangeResult newCategory(String code, String name, LocalDate from, boolean lateNotice) {
        return statutoryService.createCategory(new CreateStatutoryCategoryCommand(code, name,
                new StatutoryProposal(from, lateNotice, "Integration test", new StatutorySnapshot(true,
                        EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false,
                        List.of(new StatutorySnapshot.Row(null, name + " Row", PaidBy.COMPANY, "Not in any file", true,
                                new BigDecimal("1"), null, null, null, StatutoryRounding.UP))))));
    }

    /**
     * A category that is inactive in the law today with nothing scheduled: active from 10 days ago, then a late
     * notice makes it inactive from today (a new category must start active, rules 1a).
     */
    private UUID inactiveInLawCategory() {
        StatutoryChangeResult created = newCategory("INACT_TEST", "Inactive Law Test", today().minusDays(10), true);
        List<StatutorySnapshot.Row> rows = created.version().rows().stream()
                .map(r -> new StatutorySnapshot.Row(r.componentId(), r.name(), r.paidBy(), r.reportField(), r.active(),
                        r.ratePercent(), r.wageCeiling(), r.stopAtAge(), r.moveToComponentId(), r.rounding()))
                .toList();
        statutoryService.changeFromDate(created.categoryId(), new StatutoryProposal(today(), true,
                "Integration test: stopped", new StatutorySnapshot(false, EligibilityRule.EVERYONE, null,
                EligibilityPeriod.MONTH, false, rows)));
        return created.categoryId();
    }

    /**
     * The component dialog's form, filled the way the screen fills it. Mutable and fluent (each setter returns this),
     * so a test reads like the steps an admin takes.
     */
    private static final class Form {
        private String name;
        private String payslipName;
        private CalculationMethod method;
        private BigDecimal value;
        private Boolean inside;
        private BigDecimal min;
        private BigDecimal max;
        private Boolean wages;
        private List<UUID> ticks = new ArrayList<>();
        private List<UUID> base = new ArrayList<>();
        private Boolean ceiling;
        private PayEvent paidWhen;
        private PayComponentRequest.StartsAfterHours startsAfter;

        static Form of(String name, CalculationMethod method, String value) {
            Form f = new Form();
            f.name = name;
            f.method = method;
            f.value = dec(value);
            return f;
        }

        /** As the dialog opens a saved component: every field as stored. */
        static Form from(PayStructureVersionResponse.Component c) {
            Form f = new Form();
            f.name = c.name();
            f.payslipName = c.payslipName();
            f.method = c.calculationMethod();
            f.value = c.value();
            f.inside = c.insidePayRate();
            f.min = c.companyMin();
            f.max = c.companyMax();
            f.wages = c.countsAsWages();
            f.ticks = new ArrayList<>(c.statutoryCategoryIds());
            f.base = new ArrayList<>(c.baseComponents().stream()
                    .map(PayStructureVersionResponse.BaseRef::componentId).toList());
            f.ceiling = c.applyBonusCeiling();
            f.paidWhen = c.paidWhen();
            f.startsAfter = c.startsAfterHours() == null ? null : new PayComponentRequest.StartsAfterHours(
                    BigDecimal.valueOf(c.startsAfterHours().defaultHours()),
                    BigDecimal.valueOf(c.startsAfterHours().minHours()),
                    BigDecimal.valueOf(c.startsAfterHours().maxHours()));
            return f;
        }

        Form name(String newName) {
            name = newName;
            return this;
        }

        Form payslip(String newPayslipName) {
            payslipName = newPayslipName;
            return this;
        }

        Form method(CalculationMethod newMethod) {
            method = newMethod;
            return this;
        }

        Form value(String newValue) {
            value = dec(newValue);
            return this;
        }

        Form inside(Boolean newInside) {
            inside = newInside;
            return this;
        }

        Form limits(String lower, String upper) {
            min = dec(lower);
            max = dec(upper);
            return this;
        }

        Form wages(Boolean newWages) {
            wages = newWages;
            return this;
        }

        Form ticks(UUID... ids) {
            ticks = new ArrayList<>(Arrays.asList(ids));
            return this;
        }

        Form base(UUID... ids) {
            base = new ArrayList<>(Arrays.asList(ids));
            return this;
        }

        Form paidWhen(PayEvent event) {
            paidWhen = event;
            return this;
        }

        Form startsAfter(String defaultHours, String minHours, String maxHours) {
            startsAfter = new PayComponentRequest.StartsAfterHours(dec(defaultHours), dec(minHours), dec(maxHours));
            return this;
        }

        Form noStartsAfter() {
            startsAfter = null;
            return this;
        }

        AddPayComponentRequest add(PaySection section, long revision) {
            return new AddPayComponentRequest(section, revision, name, payslipName, method, value, inside, min, max,
                    wages, ticks, base, ceiling, paidWhen, startsAfter);
        }

        UpdatePayComponentRequest update(long revision) {
            return new UpdatePayComponentRequest(revision, name, payslipName, method, value, inside, min, max, wages,
                    ticks, base, ceiling, paidWhen, startsAfter);
        }

        ValidatePayComponentRequest validate(UUID componentId, PaySection section) {
            return new ValidatePayComponentRequest(componentId, section, "req-7", name, payslipName, method, value,
                    inside, min, max, wages, ticks, base, ceiling, paidWhen, startsAfter);
        }

        private static BigDecimal dec(String text) {
            return text == null ? null : new BigDecimal(text);
        }
    }

    // ================================================================================================== #7 add

    @Test
    void add_anAllowanceABenefitAndAnExtraPay_eachActive_atTheEndOfItsSection() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        long before = revision(dailyId);

        PayStructureDraftResponse allowance = add(dailyId, PAY_RATE_BREAKUP,
                Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"));

        assertThat(allowance.message()).isEqualTo(PayStructureTexts.saveMessage(true, "Shift Allowance",
                List.of("Week-off Work Pay", "Festival Pay")));
        assertThat(allowance.message()).startsWith("Added Shift Allowance in the draft. ")
                .contains("It is not in the base of Week-off Work Pay, Festival Pay, so that pay goes down");
        assertThat(allowance.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(tuple(RuleCodes.GAP, allowance.componentId()));
        PayStructureVersionResponse draft = allowance.draft();
        assertThat(draft.revision()).isEqualTo(before + 1).isEqualTo(revision(dailyId));
        assertThat(names(draft, PAY_RATE_BREAKUP))
                .containsExactly("Basic Pay", "House Rent Allowance", "Shift Allowance", "Conveyance Allowance");
        assertThat(orders(draft, PAY_RATE_BREAKUP)).as("renumbered in shown order").containsExactly(1, 2, 3, 4);
        PayStructureVersionResponse.Component shift = named(draft, "Shift Allowance");
        assertThat(shift.componentId()).isEqualTo(allowance.componentId());
        assertThat(shift.kind()).isEqualTo(ALLOWANCE);
        assertThat(shift.active()).isTrue();
        assertThat(shift.insidePayRate()).isTrue();
        assertThat(shift.payslipName()).as("empty payslip name = the name").isEqualTo("Shift Allowance");
        assertThat(shift.draftChange()).isEqualTo(PayStructureVersionView.DraftChange.NEW);
        assertThat(shift.canDelete()).isTrue();
        assertThat(section(draft, PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("86.665");

        PayStructureDraftResponse benefit = add(dailyId, BENEFITS, Form.of("Tool Benefit", FLAT_AMOUNT, "2"));

        assertThat(benefit.message()).isEqualTo("Added Tool Benefit in the draft.");
        assertThat(names(benefit.draft(), BENEFITS)).containsExactly("Bonus", "Earned Leave", "Tool Benefit");
        assertThat(orders(benefit.draft(), BENEFITS)).containsExactly(1, 2, 3);
        PayStructureVersionResponse.Component tool = named(benefit.draft(), "Tool Benefit");
        assertThat(tool.componentId()).isEqualTo(benefit.componentId());
        assertThat(tool.kind()).isEqualTo(ComponentKind.OTHER_BENEFIT);
        assertThat(tool.active()).isTrue();
        assertThat(tool.insidePayRate()).as("no Included choice sent = Not included").isFalse();
        assertThat(tool.companyMin()).as("empty limits = the value").isEqualByComparingTo("2");
        assertThat(tool.companyMax()).isEqualByComparingTo("2");

        PayStructureDraftResponse extra = add(dailyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50")
                .limits("0", "100").paidWhen(PayEvent.EVERY_SHIFT));

        assertThat(extra.message()).isEqualTo("Added Site Allowance in the draft.");
        assertThat(names(extra.draft(), EXTRA_PAY)).containsExactly("Overtime Pay", "Night Allowance",
                "Week-off Work Pay", "Festival Pay", "Cancellation Compensation", "Site Allowance");
        assertThat(orders(extra.draft(), EXTRA_PAY)).containsExactly(1, 2, 3, 4, 5, 6);
        PayStructureVersionResponse.Component site = named(extra.draft(), "Site Allowance");
        assertThat(site.kind()).isEqualTo(ComponentKind.OTHER_EXTRA_PAY);
        assertThat(site.active()).isTrue();
        assertThat(site.paidWhen()).isEqualTo(PayEvent.EVERY_SHIFT);
        assertThat(site.companyMin()).isEqualByComparingTo("0");
        assertThat(site.companyMax()).isEqualByComparingTo("100");

        assertThat(identityIds(dailyId)).contains(allowance.componentId(), benefit.componentId(), extra.componentId());
        assertThat(revision(dailyId)).isEqualTo(before + 3);
        assertThat(draftOf(dailyId)).isEqualTo(extra.draft());
    }

    @Test
    void add_withoutADraft_is404_andWithoutASection_is400() {
        UUID dailyId = structure(DAILY).id();

        ResourceNotFoundException noDraft = refused(ResourceNotFoundException.class, () -> controller.addComponent(
                dailyId, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5").add(PAY_RATE_BREAKUP, revision(dailyId))));
        assertThat(noDraft).hasMessage(DraftGuard.NO_DRAFT);

        start(dailyId);
        ValidationException noSection = refused(ValidationException.class, () -> controller.addComponent(dailyId,
                Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5").add(null, revision(dailyId))));
        assertThat(noSection).hasMessage(PayStructureComponentService.SECTION_REQUIRED);
    }

    // ================================================================================================== #8 edit

    @Test
    void update_aBuiltIn_savesItsSettings() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        PayStructureVersionResponse.Component night = component(draft, NIGHT_ALLOWANCE);
        Form form = Form.from(night).value("30").limits("0", "100");

        PayComponentValidationResponse validated = validateEdit(dailyId, night.componentId(), form);
        assertThat(validated.ok()).isTrue();
        assertThat(validated.problems()).isEmpty();
        assertThat(validated.formulaText()).isEqualTo("₹30 per night shift");
        assertThat(validated.requestId()).isEqualTo("req-7");

        PayStructureDraftResponse saved = update(dailyId, night.componentId(), form);

        assertThat(saved.message()).isEqualTo("Saved changes to Night Allowance in the draft.");
        assertThat(saved.componentId()).isNull();
        assertThat(saved.warnings()).isEmpty();
        PayStructureVersionResponse.Component after = component(saved.draft(), NIGHT_ALLOWANCE);
        assertThat(after.componentId()).isEqualTo(night.componentId());
        assertThat(after.value()).isEqualByComparingTo("30");
        assertThat(after.companyMin()).isEqualByComparingTo("0");
        assertThat(after.companyMax()).isEqualByComparingTo("100");
        assertThat(after.formulaText()).isEqualTo(validated.formulaText());
        assertThat(after.limitsText()).isEqualTo(validated.limitsText());
        assertThat(after.draftChange()).isEqualTo(PayStructureVersionView.DraftChange.CHANGED);
    }

    @Test
    void update_anUnknownComponent_is404() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);

        ResourceNotFoundException ex = refused(ResourceNotFoundException.class, () -> controller.updateComponent(
                dailyId, UUID.randomUUID(), Form.of("Ghost", PCT_OF_PAY_RATE, "1").update(revision(dailyId))));

        assertThat(ex).hasMessage(PayStructureComponentService.COMPONENT_NOT_FOUND);
    }

    @Test
    void aTickOnlyEdit_bySecondAdmin_bumpsTheRevision_andTheSummarysLastChanged() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        PayStructureSummaryResponse before = structure(DAILY);
        PayStructureVersionResponse.Component hra = component(draft, ALLOWANCE);
        UUID esic = category(draft, "ESIC");
        long revision = revision(dailyId);

        PayStructureDraftResponse saved = actingAs(secondAdmin, true, List.of("SUPER_ADMIN"), () -> controller
                .updateComponent(dailyId, hra.componentId(), Form.from(hra).ticks(esic).update(revision)).data());

        assertThat(component(saved.draft(), ALLOWANCE).statutoryCategoryIds()).containsExactly(esic);
        PayStructureSummaryResponse after = structure(DAILY);
        assertThat(after.revision()).isEqualTo(before.revision() + 1).isEqualTo(saved.draft().revision());
        assertThat(after.lastChangedBy()).isEqualTo(new ActorRef(secondAdmin, "Second Actor", ActorType.ADMIN));
        assertThat(before.lastChangedBy()).isEqualTo(new ActorRef(superAdmin, "Setup Actor", ActorType.ADMIN));
        assertThat(after.lastChangedAt()).isAfterOrEqualTo(before.lastChangedAt());
    }

    // ================================================================================================== NEW / CHANGED

    /** Every row of a version in shown order, as {@code "name=draftChange"}. */
    private static List<String> marks(PayStructureVersionResponse v) {
        return components(v).stream().map(c -> c.name() + "=" + c.draftChange()).toList();
    }

    /** The given Breakup marks, then Daily's Benefits and Extra Pay rows, none of them changed. */
    private static List<String> dailyMarks(String... breakup) {
        List<String> all = new ArrayList<>(Arrays.asList(breakup));
        all.addAll(List.of("Bonus=null", "Earned Leave=null", "Overtime Pay=null", "Night Allowance=null",
                "Week-off Work Pay=null", "Festival Pay=null", "Cancellation Compensation=null"));
        return all;
    }

    /**
     * Stage C2 fix F1 (mockup rules §3.8, §7.9): the marker compares a row with the latest ACTIVE version. Adding a
     * row renumbers the Breakup and deleting one leaves a hole in the numbers; neither changes the rows both versions
     * have, so neither marks them. A tick-only edit is a change.
     */
    @Test
    void draftChange_addReorderDelete_marksOnlyTheNewRow_andATickOnlyEditIsChanged() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse fresh = start(dailyId);
        UUID hra = component(fresh, ALLOWANCE).componentId();
        UUID esic = category(fresh, "ESIC");
        assertThat(marks(fresh)).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=null", "Conveyance Allowance=null"));

        // (a) the new row is NEW; the renumbered balance is not a change
        PayStructureDraftResponse added = add(dailyId, PAY_RATE_BREAKUP,
                Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"));
        UUID shift = added.componentId();
        assertThat(marks(added.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=null", "Shift Allowance=NEW", "Conveyance Allowance=null"));

        // (b) moving the new row above HRA moves no shared row among the shared rows
        PayStructureDraftResponse moved = order(dailyId, shift, hra);
        assertThat(marks(moved.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "Shift Allowance=NEW", "House Rent Allowance=null", "Conveyance Allowance=null"));

        // (c) deleting it leaves a hole in the numbers, which is not a change either
        PayStructureDraftResponse deleted = delete(dailyId, shift);
        assertThat(orders(deleted.draft(), PAY_RATE_BREAKUP)).as("delete does not renumber").containsExactly(1, 3, 4);
        assertThat(marks(deleted.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=null", "Conveyance Allowance=null"));

        // (e) a tick-only edit
        PayStructureDraftResponse ticked = update(dailyId, hra,
                Form.from(component(deleted.draft(), ALLOWANCE)).ticks(esic));
        assertThat(marks(ticked.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=CHANGED", "Conveyance Allowance=null"));
        assertThat(draftOf(dailyId)).as("GET #4 shows the same markers").isEqualTo(ticked.draft());
    }

    /**
     * F1 (d): once an allowance is in the latest ACTIVE version, moving it above HRA changes the order of the rows
     * both versions have, so both moved rows are CHANGED; Basic and the balance keep their places. Moving it back
     * clears both.
     */
    @Test
    void draftChange_reorderingSharedAllowances_marksBothMovedRows() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse fresh = start(dailyId);
        UUID hra = component(fresh, ALLOWANCE).componentId();
        UUID shift = add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5")).componentId();
        long revision = revision(dailyId);
        PayStructureDraftResponse activated = asSuperAdmin(() -> controller.activate(dailyId,
                new PayStructureActivateRequest(today().plusDays(1), "Shift Allowance", revision)).data());
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        PayStructureVersionResponse v3 = start(dailyId);
        assertThat(marks(v3)).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=null", "Shift Allowance=null", "Conveyance Allowance=null"));

        PayStructureDraftResponse moved = order(dailyId, shift, hra);

        assertThat(marks(moved.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "Shift Allowance=CHANGED", "House Rent Allowance=CHANGED",
                "Conveyance Allowance=null"));

        PayStructureDraftResponse back = order(dailyId, hra, shift);

        assertThat(marks(back.draft())).containsExactlyElementsOf(dailyMarks(
                "Basic Pay=null", "House Rent Allowance=null", "Shift Allowance=null", "Conveyance Allowance=null"));
    }

    // ================================================================================================== D6 messages

    @Test
    void f01_aDuplicateName_isOneProblem_andValidateSaysTheSame() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"));
        Form duplicate = Form.of("  shift   ALLOWANCE ", PCT_OF_PAY_RATE, "5");
        String message = "“shift ALLOWANCE” already exists in this Pay Structure (names ignore capital letters and "
                + "spaces).";

        PayComponentValidationResponse validated = validateNew(dailyId, PAY_RATE_BREAKUP, duplicate);
        BusinessRuleException saved = refused(() -> controller.addComponent(dailyId,
                duplicate.add(PAY_RATE_BREAKUP, revision(dailyId))));

        assertOneProblem(saved, "name", message);
        assertSameAsValidate(validated, saved);
        assertThat(validated.problems()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(tuple(RuleCodes.NAME_TAKEN_HERE, null));
        assertThat(names(draftOf(dailyId), PAY_RATE_BREAKUP)).filteredOn(n -> n.contains("hift")).hasSize(1);
    }

    @Test
    void f09_over100Percent_isOneProblem_then15PercentFits() {
        UUID hourlyId = structure(HOURLY).id();
        start(hourlyId);
        Form site = Form.of("Site Allowance", PCT_OF_PAY_RATE, "30");

        PayComponentValidationResponse validated = validateNew(hourlyId, PAY_RATE_BREAKUP, site);
        BusinessRuleException saved = refused(() -> controller.addComponent(hourlyId,
                site.add(PAY_RATE_BREAKUP, revision(hourlyId))));

        assertOneProblem(saved, "value", "This save would make the inside of the pay rate 111.665%, so nothing would be "
                + "left for the balance. It must be 100% or less: lower a %, or set a benefit to Not included.");
        assertSameAsValidate(validated, saved);
        assertThat(validated.pctUse().used()).isEqualByComparingTo("111.665");
        assertThat(validated.pctUse().over()).isTrue();

        PayStructureDraftResponse fits = add(hourlyId, PAY_RATE_BREAKUP, site.value("15"));
        assertThat(section(fits.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("96.665");
        assertThat(section(fits.draft(), PAY_RATE_BREAKUP).pctUse().balance()).isEqualByComparingTo("3.335");
    }

    @Test
    void f21_overtimeRules_emptyBase_startsAfterOrder_andTheFormulaInWords() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        PayStructureVersionResponse.Component overtime = component(draft, OVERTIME_PAY);
        UUID basic = component(draft, BASIC_PAY).componentId();
        UUID hra = component(draft, ALLOWANCE).componentId();

        Form emptyBase = Form.from(overtime).base();
        PayComponentValidationResponse validated = validateEdit(dailyId, overtime.componentId(), emptyBase);
        BusinessRuleException saved = refused(() -> controller.updateComponent(dailyId, overtime.componentId(),
                emptyBase.update(revision(dailyId))));
        assertOneProblem(saved, "baseComponentIds", "Tick at least one component under “Of which components?”. "
                + "Without a base, overtime would pay ₹0 an hour.");
        assertSameAsValidate(validated, saved);

        BusinessRuleException order = refused(() -> controller.updateComponent(dailyId, overtime.componentId(),
                Form.from(overtime).startsAfter("9", "0", "4").update(revision(dailyId))));
        assertOneProblem(order, "startsAfterHours.defaultHours", "“Starts after” hours must be: lower ≤ default ≤ upper.");

        Form basicAndHra = Form.from(overtime).base(basic, hra);
        PayComponentValidationResponse fine = validateEdit(dailyId, overtime.componentId(), basicAndHra);
        assertThat(fine.ok()).isTrue();
        assertThat(fine.formulaText())
                .isEqualTo("2 × hourly rate of Basic Pay + House Rent Allowance, per overtime hour, starts after 1 h");
        PayStructureDraftResponse res = update(dailyId, overtime.componentId(), basicAndHra);
        assertThat(component(res.draft(), OVERTIME_PAY).baseComponents())
                .extracting(PayStructureVersionResponse.BaseRef::name)
                .containsExactly("Basic Pay", "House Rent Allowance");
    }

    @Test
    void validateProblems_equalSaves422_forManyProblemsAtOnce() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        Form broken = Form.of("   ", null, "-1");

        PayComponentValidationResponse validated = validateNew(dailyId, PAY_RATE_BREAKUP, broken);
        BusinessRuleException saved = refused(() -> controller.addComponent(dailyId,
                broken.add(PAY_RATE_BREAKUP, revision(dailyId))));

        assertThat(validated.problems()).extracting(RuleProblemResponse::field)
                .containsExactly("name", "calculationMethod", "value");
        assertThat(saved).hasMessage("The change has 3 problems. Fix them and try again.");
        assertSameAsValidate(validated, saved);
    }

    // ================================================================================================== #9 validate

    @Test
    void validate_aNewComponent_writesNothing_andNeverShowsItsTemporaryId() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        long components = rowCount("pay_component");
        long rows = rowCount("pay_structure_component");
        long revision = revision(dailyId);

        PayComponentValidationResponse v = validateNew(dailyId, PAY_RATE_BREAKUP,
                Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5"));

        assertThat(v.ok()).isTrue();
        assertThat(v.problems()).isEmpty();
        assertThat(v.revision()).isEqualTo(revision);
        assertThat(v.requestId()).isEqualTo("req-7");
        assertThat(v.methods()).containsExactly(PCT_OF_PAY_RATE, PCT_OF_COMPONENTS);
        assertThat(v.effectiveMethod()).isEqualTo(PCT_OF_PAY_RATE);
        assertThat(v.formulaText()).isEqualTo("5% of Pay Rate, limited to what is left");
        assertThat(v.pctUse().used()).isEqualByComparingTo("86.665");
        assertThat(v.baseCandidates()).extracting(c -> c.name()).containsExactly("Basic Pay", "House Rent Allowance");
        assertThat(v.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::componentId)
                .containsExactly(tuple(RuleCodes.GAP, null));
        assertThat(v.checks().blocks()).isEmpty();
        assertThat(v.checks().warnings()).extracting(RuleProblemResponse::code).contains(RuleCodes.GAP);
        assertThat(v.pctUse().rows()).extracting(r -> r.name()).contains("Shift Allowance");
        Set<UUID> known = identityIds(dailyId);
        assertThat(v.pctUse().rows()).allSatisfy(r -> assertThat(r.componentId() == null
                || known.contains(r.componentId())).isTrue());

        assertThat(rowCount("pay_component")).isEqualTo(components);
        assertThat(rowCount("pay_structure_component")).isEqualTo(rows);
        assertThat(revision(dailyId)).isEqualTo(revision);
    }

    @Test
    void validate_unknownComponent_is404_noSection_is400_noDraft_is404() {
        UUID dailyId = structure(DAILY).id();
        Form form = Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5");

        assertThat(refused(ResourceNotFoundException.class, () -> controller.validateComponent(dailyId,
                form.validate(null, PAY_RATE_BREAKUP)))).hasMessage(DraftGuard.NO_DRAFT);
        start(dailyId);
        assertThat(refused(ResourceNotFoundException.class, () -> controller.validateComponent(dailyId,
                form.validate(UUID.randomUUID(), null)))).hasMessage(PayStructureComponentService.COMPONENT_NOT_FOUND);
        assertThat(refused(ValidationException.class, () -> controller.validateComponent(dailyId,
                form.validate(null, null)))).hasMessage(PayStructureComponentService.SECTION_REQUIRED);
    }

    // ================================================================================================== D17

    @Test
    void d17_breakupLimitsAreIgnored_andInsideIsFixedBySection() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);

        PayStructureDraftResponse allowance = add(dailyId, PAY_RATE_BREAKUP,
                Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5").limits("1", "2").inside(false));
        PayStructureVersionResponse.Component shift = named(allowance.draft(), "Shift Allowance");
        assertThat(shift.companyMin()).isNull();
        assertThat(shift.companyMax()).isNull();
        assertThat(shift.insidePayRate()).isTrue();

        PayStructureDraftResponse extra = add(dailyId, EXTRA_PAY, Form.of("Site Allowance", FLAT_AMOUNT, "50")
                .paidWhen(PayEvent.EVERY_SHIFT).inside(true));
        assertThat(named(extra.draft(), "Site Allowance").insidePayRate()).isFalse();
    }

    @Test
    void d17_theBalanceAndCancellation_haveNoMethod_andCancellationIsNotWages() {
        UUID hourlyId = structure(HOURLY).id();
        PayStructureVersionResponse draft = start(hourlyId);
        PayStructureVersionResponse.Component balance = component(draft, BALANCE_OF_PAY_RATE);
        PayStructureVersionResponse.Component cancellation = component(draft, CANCELLATION_COMPENSATION);
        UUID epf = category(draft, "EPF");

        assertOneProblem(refused(() -> controller.updateComponent(hourlyId, balance.componentId(),
                        Form.from(balance).method(PCT_OF_PAY_RATE).update(revision(hourlyId)))),
                "calculationMethod", "Conveyance Allowance has no method or value.");
        assertOneProblem(refused(() -> controller.updateComponent(hourlyId, cancellation.componentId(),
                        Form.from(cancellation).wages(true).update(revision(hourlyId)))),
                "countsAsWages", "Cancellation Compensation is not wages, so it can’t be ticked or count as wages.");
        assertOneProblem(refused(() -> controller.updateComponent(hourlyId, cancellation.componentId(),
                        Form.from(cancellation).ticks(epf).update(revision(hourlyId)))),
                "statutoryCategoryIds", "Cancellation Compensation is not wages, so it can’t be ticked or count as "
                        + "wages.");

        PayStructureDraftResponse renamed = update(hourlyId, balance.componentId(),
                Form.from(balance).name("Special Allowance").payslip("Special"));
        assertThat(renamed.message()).isEqualTo("Saved changes to Special Allowance in the draft.");
        assertThat(names(renamed.draft(), PAY_RATE_BREAKUP)).last().isEqualTo("Special Allowance");
        assertThat(component(renamed.draft(), BALANCE_OF_PAY_RATE).calculationMethod()).isNull();
    }

    // ================================================================================================== D11

    @Test
    void d11_fieldLimits_areBusinessRules_withTheirOwnTexts() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        PayStructureVersionResponse.Component overtime = component(draft, OVERTIME_PAY);

        assertOneProblem(refused(() -> controller.addComponent(dailyId, Form.of("Shift Allowance", PCT_OF_PAY_RATE,
                        "5.12345").add(PAY_RATE_BREAKUP, revision(dailyId)))),
                "value", "Value can have at most 4 decimals.");
        assertOneProblem(refused(() -> controller.updateComponent(dailyId, overtime.componentId(),
                        Form.from(overtime).startsAfter("1.5", "0", "4").update(revision(dailyId)))),
                "startsAfterHours.defaultHours", "“Starts after” hours must be whole hours from 0 to 24.");

        Form missing = Form.from(overtime).noStartsAfter();
        assertOneProblem(refused(() -> controller.updateComponent(dailyId, overtime.componentId(),
                        missing.update(revision(dailyId)))),
                "startsAfterHours.defaultHours", "Enter the “Starts after” hours: default, lower and upper.");
        PayComponentValidationResponse v = validateEdit(dailyId, overtime.componentId(), missing);
        assertThat(v.problems()).extracting(RuleProblemResponse::code).containsExactly(RuleCodes.STARTS_AFTER_REQUIRED);
        assertThat(v.formulaText()).as("nothing to describe").isNull();
        assertThat(v.limitsText()).isNull();
        assertOneProblem(refused(() -> controller.updateComponent(dailyId, overtime.componentId(),
                        Form.from(overtime).startsAfter("1", null, "4").update(revision(dailyId)))),
                "startsAfterHours.minHours", "Enter the “Starts after” hours: default, lower and upper.");

        UUID unknown = UUID.randomUUID();
        Form ticked = Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5").ticks(unknown);
        assertOneProblem(refused(() -> controller.addComponent(dailyId, ticked.add(PAY_RATE_BREAKUP,
                revision(dailyId)))), "statutoryCategoryIds", "Unknown statutory category.");
        assertThat(validateNew(dailyId, PAY_RATE_BREAKUP, ticked).problems())
                .extracting(RuleProblemResponse::code, RuleProblemResponse::detailId)
                .containsExactly(tuple(RuleCodes.CATEGORY_UNKNOWN, unknown));
    }

    // ================================================================================================== #10 delete

    @Test
    void d8_builtIns_componentsInABase_andActivatedOnes_cantBeDeleted() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        PayStructureVersionResponse.Component basic = component(draft, BASIC_PAY);
        PayStructureVersionResponse.Component hra = component(draft, ALLOWANCE);

        assertOneProblem(refused(() -> controller.deleteComponent(dailyId, basic.componentId(), revision(dailyId))),
                null, "Basic Pay is a built-in, so it can’t be deleted.");
        PayStructureVersionResponse.Component overtime = component(draft, OVERTIME_PAY);
        assertOneProblem(refused(() -> controller.deleteComponent(dailyId, overtime.componentId(), revision(dailyId))),
                null, overtime.name() + " is a built-in, so it can’t be deleted. Make it inactive instead.");

        BusinessRuleException both = refused(() -> controller.deleteComponent(dailyId, hra.componentId(),
                revision(dailyId)));
        assertThat(both).hasMessage(TWO_PROBLEMS);
        assertThat(both.getFieldErrors()).extracting(ApiError.FieldError::message).containsExactly(
                "House Rent Allowance is in an activated version, so it can’t be deleted. Make it inactive instead.",
                "House Rent Allowance is in the base of Week-off Work Pay, Festival Pay. Untick it there first.");

        UUID shift = add(dailyId, PAY_RATE_BREAKUP, Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5")).componentId();
        add(dailyId, PAY_RATE_BREAKUP, Form.of("Food Allowance", PCT_OF_COMPONENTS, "10").base(shift));
        assertOneProblem(refused(() -> controller.deleteComponent(dailyId, shift, revision(dailyId))),
                null, "Shift Allowance is in the base of Food Allowance. Untick it there first.");
        assertThat(named(draftOf(dailyId), "Shift Allowance").canDelete()).isFalse();
    }

    @Test
    void d8_aComponentOfAnActivatedVersion_cantBeDeleted() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        UUID tool = add(dailyId, BENEFITS, Form.of("Tool Benefit", FLAT_AMOUNT, "2")).componentId();
        long revision = revision(dailyId);
        PayStructureDraftResponse activated = asSuperAdmin(() -> controller.activate(dailyId,
                new PayStructureActivateRequest(today().plusDays(1), "Tool Benefit", revision)).data());
        assertThat(activated.draft().state()).isEqualTo(PayStructureVersionState.ACTIVE);
        PayStructureVersionResponse v3 = start(dailyId);
        assertThat(named(v3, "Tool Benefit").canDelete()).isFalse();

        assertOneProblem(refused(() -> controller.deleteComponent(dailyId, tool, revision(dailyId))),
                null, "Tool Benefit is in an activated version, so it can’t be deleted. Make it inactive instead.");
    }

    @Test
    void d8_aNewPlainComponent_isDeleted_withItsIdentity() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        PayStructureDraftResponse added = add(dailyId, BENEFITS, Form.of("Tool Benefit", FLAT_AMOUNT, "2"));
        UUID tool = added.componentId();
        assertThat(named(added.draft(), "Tool Benefit").canDelete()).isTrue();
        long before = revision(dailyId);

        PayStructureDraftResponse deleted = delete(dailyId, tool);

        assertThat(deleted.message()).isEqualTo("Deleted Tool Benefit from the draft.");
        assertThat(names(deleted.draft(), BENEFITS)).containsExactly("Bonus", "Earned Leave");
        assertThat(identityIds(dailyId)).doesNotContain(tool);
        assertThat(deleted.draft().revision()).isEqualTo(before + 1);
        assertThat(refused(ResourceNotFoundException.class, () -> controller.deleteComponent(dailyId, tool,
                revision(dailyId)))).hasMessage(PayStructureComponentService.COMPONENT_NOT_FOUND);
    }

    // ================================================================================================== #17 status

    @Test
    void d23_basicCantBeMadeInactive() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        UUID basic = component(draft, BASIC_PAY).componentId();

        assertOneProblem(refused(() -> controller.changeStatus(dailyId, basic,
                        new PayComponentStatusRequest(false, revision(dailyId)))),
                null, "Basic Pay is always needed, so it can’t be made inactive.");
        assertThat(component(draftOf(dailyId), BASIC_PAY).active()).isTrue();
    }

    @Test
    void d23_bonusAndEarnedLeaveCantBeMadeInactive() {
        // Plan §18 AJ-4 (step 1g): every vacancy pays Bonus and Earned Leave.
        UUID salaryId = structure(SALARY).id();
        PayStructureVersionResponse draft = start(salaryId);
        UUID bonus = component(draft, STATUTORY_BONUS).componentId();
        UUID el = component(draft, EARNED_LEAVE).componentId();

        assertOneProblem(refused(() -> controller.changeStatus(salaryId, bonus,
                        new PayComponentStatusRequest(false, revision(salaryId)))),
                null, "Bonus is always paid, so it can’t be made inactive.");
        assertOneProblem(refused(() -> controller.changeStatus(salaryId, el,
                        new PayComponentStatusRequest(false, revision(salaryId)))),
                null, "Earned Leave is always paid, so it can’t be made inactive.");
        PayStructureVersionResponse after = draftOf(salaryId);
        assertThat(component(after, STATUTORY_BONUS).active()).isTrue();
        assertThat(component(after, EARNED_LEAVE).active()).isTrue();
        assertThat(component(after, STATUTORY_BONUS).canBeInactive()).isFalse();
        assertThat(component(after, EARNED_LEAVE).canBeInactive()).isFalse();
    }

    @Test
    void d23_offIsNeverRefused_butBackOnOver100Is() {
        UUID hourlyId = structure(HOURLY).id();
        start(hourlyId);
        UUID site = add(hourlyId, PAY_RATE_BREAKUP, Form.of("Site Allowance", PCT_OF_PAY_RATE, "15")).componentId();

        PayStructureDraftResponse off = status(hourlyId, site, false);
        assertThat(off.message()).isEqualTo("Site Allowance is now inactive in the draft.");
        assertThat(named(off.draft(), "Site Allowance").active()).isFalse();
        assertThat(section(off.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("81.665");

        add(hourlyId, PAY_RATE_BREAKUP, Form.of("Food Allowance", PCT_OF_PAY_RATE, "15"));
        assertOneProblem(refused(() -> controller.changeStatus(hourlyId, site,
                        new PayComponentStatusRequest(true, revision(hourlyId)))),
                null, "Switching Site Allowance back on would make the inside of the pay rate 111.665%. Lower a % "
                        + "first: it must be 100% or less.");
        assertThat(named(draftOf(hourlyId), "Site Allowance").active()).isFalse();
    }

    @Test
    void d23_otherProblemsTheChangeAdds_comeBackAsWarnings() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        UUID hra = component(draft, ALLOWANCE).componentId();
        UUID weekOff = component(draft, WEEK_OFF_WORK_PAY).componentId();
        UUID festival = component(draft, FESTIVAL_PAY).componentId();

        PayStructureDraftResponse off = status(dailyId, hra, false);

        assertThat(off.message()).isEqualTo("House Rent Allowance is now inactive in the draft.");
        assertThat(off.warnings()).extracting(RuleProblemResponse::code, RuleProblemResponse::severity,
                        RuleProblemResponse::componentId, RuleProblemResponse::detailId, RuleProblemResponse::message)
                .containsExactly(
                        tuple(RuleCodes.BASE_INACTIVE, RuleProblem.Severity.WARN, weekOff, hra,
                                "Week-off Work Pay uses House Rent Allowance, which is inactive, so that part counts "
                                        + "as ₹0."),
                        tuple(RuleCodes.BASE_INACTIVE, RuleProblem.Severity.WARN, festival, hra,
                                "Festival Pay uses House Rent Allowance, which is inactive, so that part counts as "
                                        + "₹0."));
        assertThat(component(off.draft(), ALLOWANCE).active()).isFalse();
        assertThat(off.draft().checks().blocks()).isEmpty();
    }

    // ================================================================================================== #11 order

    @Test
    void reorder_mustListEveryAllowanceExactlyOnce() {
        UUID hourlyId = structure(HOURLY).id();
        PayStructureVersionResponse draft = start(hourlyId);
        UUID basic = component(draft, BASIC_PAY).componentId();
        UUID hra = component(draft, ALLOWANCE).componentId();
        UUID food = add(hourlyId, PAY_RATE_BREAKUP, Form.of("Food Allowance", PCT_OF_PAY_RATE, "1")).componentId();
        String message = "The order must list every allowance of this draft exactly once.";

        assertOneProblem(refused(() -> controller.reorder(hourlyId,
                new PayStructureOrderRequest(List.of(food), revision(hourlyId)))), "allowanceIds", message);
        assertOneProblem(refused(() -> controller.reorder(hourlyId,
                new PayStructureOrderRequest(List.of(food, hra, food), revision(hourlyId)))), "allowanceIds", message);
        assertOneProblem(refused(() -> controller.reorder(hourlyId,
                new PayStructureOrderRequest(List.of(basic, food, hra), revision(hourlyId)))), "allowanceIds", message);
    }

    @Test
    void f07_anOrderThatPutsAnAllowanceAboveItsBase_isRefused_andAGoodOneRenumbers() {
        UUID hourlyId = structure(HOURLY).id();
        PayStructureVersionResponse draft = start(hourlyId);
        UUID hra = component(draft, ALLOWANCE).componentId();
        PayStructureDraftResponse shiftAdded = add(hourlyId, PAY_RATE_BREAKUP,
                Form.of("Shift Allowance", PCT_OF_COMPONENTS, "10").base(hra));
        assertThat(section(shiftAdded.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("84.165");
        UUID shift = shiftAdded.componentId();
        PayStructureDraftResponse foodAdded = add(hourlyId, PAY_RATE_BREAKUP,
                Form.of("Food Allowance", PCT_OF_PAY_RATE, "1"));
        assertThat(section(foodAdded.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("85.165");
        UUID food = foodAdded.componentId();
        assertThat(names(foodAdded.draft(), PAY_RATE_BREAKUP)).containsExactly("Basic Pay", "House Rent Allowance",
                "Shift Allowance", "Food Allowance", "Conveyance Allowance");

        assertOneProblem(refused(() -> controller.reorder(hourlyId,
                        new PayStructureOrderRequest(List.of(shift, hra, food), revision(hourlyId)))),
                "baseComponentIds", "Can’t use this order: Shift Allowance uses House Rent Allowance, which is worked "
                        + "out after it.");

        PayStructureDraftResponse moved = order(hourlyId, hra, food, shift);

        assertThat(moved.message()).isEqualTo(PayStructureComponentService.ORDER_SAVED);
        assertThat(names(moved.draft(), PAY_RATE_BREAKUP)).containsExactly("Basic Pay", "House Rent Allowance",
                "Food Allowance", "Shift Allowance", "Conveyance Allowance");
        assertThat(orders(moved.draft(), PAY_RATE_BREAKUP)).containsExactly(1, 2, 3, 4, 5);
        assertThat(section(moved.draft(), PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("85.165");
    }

    // ================================================================================================== #12 switch row

    @Test
    void d9_switchRow_inactiveInLawRefused_scheduledAllowed_offAlwaysAllowed_unknownRefused() {
        UUID salaryId = structure(SALARY).id();
        PayStructureVersionResponse draft = start(salaryId);
        UUID esic = category(draft, "ESIC");
        UUID inactive = inactiveInLawCategory();
        UUID scheduled = newCategory("SCHED_TEST", "Scheduled Law Test", today().plusDays(10), false).categoryId();

        assertOneProblem(refused(() -> controller.switchCategories(salaryId,
                        new PayStructureSwitchRowRequest(List.of(on(inactive)), revision(salaryId)))),
                "categories", "Inactive Law Test is inactive in the law, so it can’t be switched on.");

        PayStructureDraftResponse prepared = switchRow(salaryId, on(scheduled));
        assertThat(prepared.message()).isEqualTo("Scheduled Law Test switched on for Salary in the draft.");
        PayStructureVersionResponse.StatutorySwitch row = prepared.draft().statutoryCategories().stream()
                .filter(s -> s.statutoryCategoryId().equals(scheduled)).findFirst().orElseThrow();
        assertThat(row.enabled()).isTrue();
        assertThat(row.activeInLaw()).as("its first version starts later").isFalse();

        PayStructureDraftResponse offs = switchRow(salaryId, off(inactive), off(esic));
        assertThat(offs.message()).isEqualTo("Inactive Law Test switched off for Salary in the draft. ESIC switched "
                + "off for Salary in the draft.");
        assertThat(offs.draft().statutoryCategories())
                .filteredOn(s -> s.statutoryCategoryId().equals(esic))
                .extracting(PayStructureVersionResponse.StatutorySwitch::enabled).containsExactly(false);
        assertThat(switchRows.findByPayStructureVersionId(draft.versionId()))
                .extracting(PayStructureStatutoryCategory::getStatutoryCategoryId,
                        PayStructureStatutoryCategory::isEnabled)
                .contains(tuple(scheduled, true), tuple(inactive, false), tuple(esic, false));

        UUID unknown = UUID.randomUUID();
        assertOneProblem(refused(() -> controller.switchCategories(salaryId,
                        new PayStructureSwitchRowRequest(List.of(on(unknown)), revision(salaryId)))),
                "categories", "Unknown statutory category.");
    }

    // ================================================================================================== Ex12 set-up

    @Test
    void example12_bonusOnBasicAndHra_makesTheInsideOfTheRate83_7475() {
        UUID hourlyId = structure(HOURLY).id();
        PayStructureVersionResponse draft = start(hourlyId);
        PayStructureVersionResponse.Component bonus = component(draft, STATUTORY_BONUS);
        UUID basic = component(draft, BASIC_PAY).componentId();
        UUID hra = component(draft, ALLOWANCE).componentId();
        UUID weekOff = component(draft, WEEK_OFF_WORK_PAY).componentId();
        UUID festival = component(draft, FESTIVAL_PAY).componentId();

        PayStructureDraftResponse saved = update(hourlyId, bonus.componentId(),
                Form.from(bonus).base(basic, hra, weekOff, festival));

        assertThat(saved.message()).isEqualTo("Saved changes to Bonus in the draft.");
        PayStructureVersionResponse version = asSuperAdmin(() -> controller.version(hourlyId, draft.versionId()).data());
        assertThat(section(version, PAY_RATE_BREAKUP).pctUse().used()).isEqualByComparingTo("83.7475");
        assertThat(component(version, STATUTORY_BONUS).baseComponents())
                .extracting(PayStructureVersionResponse.BaseRef::name)
                .containsExactly("Basic Pay", "House Rent Allowance", "Week-off Work Pay", "Festival Pay");
    }

    // ================================================================================================== authorization

    @Test
    void everyComponentEdit_andValidate_needSuperAdmin() {
        UUID dailyId = structure(DAILY).id();
        PayStructureVersionResponse draft = start(dailyId);
        UUID hra = component(draft, ALLOWANCE).componentId();
        long revision = revision(dailyId);
        Form form = Form.of("Shift Allowance", PCT_OF_PAY_RATE, "5");

        actingAs(UUID.randomUUID(), false, List.of("payroll.setup_view"), () -> {
            assertThatThrownBy(() -> controller.addComponent(dailyId, form.add(PAY_RATE_BREAKUP, revision)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.updateComponent(dailyId, hra, form.update(revision)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.validateComponent(dailyId, form.validate(null, PAY_RATE_BREAKUP)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.deleteComponent(dailyId, hra, revision))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.reorder(dailyId, new PayStructureOrderRequest(List.of(hra), revision)))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.switchCategories(dailyId, new PayStructureSwitchRowRequest(
                    List.of(off(category(draft, "ESIC"))), revision))).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> controller.changeStatus(dailyId, hra,
                    new PayComponentStatusRequest(false, revision))).isInstanceOf(AccessDeniedException.class);
            return null;
        });
        assertThat(revision(dailyId)).isEqualTo(revision);
    }
}
