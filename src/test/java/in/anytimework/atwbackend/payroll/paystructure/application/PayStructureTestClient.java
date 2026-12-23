package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.AddPayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentValidationResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureDraftResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureFormRulesResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureOrderRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSwitchRowRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureTryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.TryPayStructureRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.UpdatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.ValidatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Test support for the Pay Structure integration tests written in step 1b stage C2: it drives the real,
 * Spring-proxied {@link AdminPayStructureController} under a simulated JWT, the way the existing classes' private
 * helpers do ({@code StatutoryAuthorizationIntegrationTest.actingAs}).
 *
 * <p>A plain class built from autowired beans, <b>not</b> a Spring bean: a test {@code @Component} would be picked up
 * by component scanning and change the one application context the whole suite shares.</p>
 *
 * <p><b>Revisions.</b> Every draft write reads the structure's revision from the database just before it: a refused
 * write inside one test transaction keeps the revision bump {@link DraftGuard} made before the rules ran (see
 * {@code PayStructureComponentIntegrationTest}).</p>
 */
final class PayStructureTestClient {

    static final String SETUP_VIEW = "payroll.setup_view";
    static final String SUPER_ADMIN = "SUPER_ADMIN";

    private final AdminPayStructureController controller;
    private final PayStructureRepository structures;
    private final JwtAuthenticationConverter jwtAuthenticationConverter;
    private final UUID superAdmin;

    PayStructureTestClient(AdminPayStructureController controller, PayStructureRepository structures,
                           JwtAuthenticationConverter jwtAuthenticationConverter, UUID superAdmin) {
        this.controller = controller;
        this.structures = structures;
        this.jwtAuthenticationConverter = jwtAuthenticationConverter;
        this.superAdmin = superAdmin;
    }

    /**
     * Saves a Super Admin. Activate stores the signed-in admin ({@code activated_by} references {@code admin_user}),
     * so the actor must be a real row.
     */
    static UUID saveSuperAdmin(AdminUserRepository adminUsers, PasswordEncoder passwordEncoder, String prefix,
                               String fullName) {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        return adminUsers.save(new AdminUser(prefix + "-" + unique, prefix + "-" + unique + "@example.com",
                passwordEncoder.encode("Whatever@123"), fullName, null, true, false)).getId();
    }

    UUID superAdmin() {
        return superAdmin;
    }

    AdminPayStructureController controller() {
        return controller;
    }

    // ================================================================================================== security

    /** A JWT with these claims in this thread's SecurityContext while {@code action} runs. */
    <T> T actingAs(UUID adminId, boolean isSuperAdmin, List<String> authorities, Supplier<T> action) {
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

    <T> T asSuperAdmin(Supplier<T> action) {
        return actingAs(superAdmin, true, List.of(SUPER_ADMIN), action);
    }

    /** A staff member holding only {@code payroll.setup_view}. */
    <T> T asViewer(Supplier<T> action) {
        return actingAs(UUID.randomUUID(), false, List.of(SETUP_VIEW), action);
    }

    /** The exception a call gives as the Super Admin (fails when it gives none or another type). */
    <T extends ApplicationException> T refused(Class<T> type, Runnable call) {
        return asSuperAdmin(() -> {
            T ex = catchThrowableOfType(type, call::run);
            assertThat(ex).as("expected %s", type.getSimpleName()).isNotNull();
            return ex;
        });
    }

    // ================================================================================================== reads

    PayStructureSummaryResponse structure(PayStructureType type) {
        return asSuperAdmin(() -> controller.list().data()).stream().filter(s -> s.vacancyType() == type).findFirst()
                .orElseThrow();
    }

    /** The structure's revision now, read from the database (see the class Javadoc). */
    long revision(UUID structureId) {
        return structures.findById(structureId).orElseThrow().revision();
    }

    PayStructureType typeOf(UUID structureId) {
        return structures.findById(structureId).orElseThrow().getVacancyType();
    }

    PayStructureFormRulesResponse formRules(PayStructureType type) {
        return asViewer(() -> controller.formRules(type).data());
    }

    List<PayStructureVersionSummaryResponse> versions(UUID structureId) {
        return asViewer(() -> controller.versions(structureId).data());
    }

    PayStructureVersionResponse version(UUID structureId, UUID versionId) {
        return asSuperAdmin(() -> controller.version(structureId, versionId).data());
    }

    /** The structure's draft as GET #4 returns it now. */
    PayStructureVersionResponse draftOf(UUID structureId) {
        UUID draftId = structure(typeOf(structureId)).draft().versionId();
        return version(structureId, draftId);
    }

    PayStructureActivationCheckResponse check(UUID structureId, LocalDate effectiveFrom) {
        return asSuperAdmin(() -> controller.activationCheck(structureId,
                new PayStructureActivationCheckRequest(effectiveFrom)).data());
    }

    PayStructureTryResponse tryIt(UUID versionId, TryPayStructureRequest request) {
        return asViewer(() -> controller.tryIt(versionId, request).data());
    }

    // ================================================================================================== draft writes

    PayStructureDraftResponse start(UUID structureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.startDraft(structureId, new PayStructureRevisionRequest(revision)).data());
    }

    PayStructureDraftResponse copy(UUID structureId, UUID sourceStructureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.copyFrom(structureId, sourceStructureId,
                new PayStructureRevisionRequest(revision)).data());
    }

    PayStructureSummaryResponse discard(UUID structureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.discard(structureId, revision).data());
    }

    PayStructureDraftResponse activate(UUID structureId, LocalDate effectiveFrom, String note) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.activate(structureId,
                new PayStructureActivateRequest(effectiveFrom, note, revision)).data());
    }

    PayStructureDraftResponse add(UUID structureId, PaySection section, Form form) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.addComponent(structureId, form.add(section, revision)).data());
    }

    PayStructureDraftResponse update(UUID structureId, UUID componentId, Form form) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.updateComponent(structureId, componentId, form.update(revision)).data());
    }

    PayComponentValidationResponse validateNew(UUID structureId, PaySection section, Form form) {
        return asSuperAdmin(() -> controller.validateComponent(structureId, form.validate(null, section)).data());
    }

    PayComponentValidationResponse validateEdit(UUID structureId, UUID componentId, Form form) {
        return asSuperAdmin(() -> controller.validateComponent(structureId, form.validate(componentId, null)).data());
    }

    PayStructureDraftResponse delete(UUID structureId, UUID componentId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.deleteComponent(structureId, componentId, revision).data());
    }

    PayStructureDraftResponse order(UUID structureId, UUID... allowanceIds) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.reorder(structureId,
                new PayStructureOrderRequest(Arrays.asList(allowanceIds), revision)).data());
    }

    PayStructureDraftResponse status(UUID structureId, UUID componentId, boolean active) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.changeStatus(structureId, componentId,
                new PayComponentStatusRequest(active, revision)).data());
    }

    PayStructureDraftResponse switchRow(UUID structureId, PayStructureSwitchRowRequest.Category... categories) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.switchCategories(structureId,
                new PayStructureSwitchRowRequest(List.of(categories), revision)).data());
    }

    static PayStructureSwitchRowRequest.Category on(UUID categoryId) {
        return new PayStructureSwitchRowRequest.Category(categoryId, true);
    }

    static PayStructureSwitchRowRequest.Category off(UUID categoryId) {
        return new PayStructureSwitchRowRequest.Category(categoryId, false);
    }

    // ================================================================================================== responses

    static List<PayStructureVersionResponse.Component> components(PayStructureVersionResponse v) {
        return v.sections().stream().flatMap(s -> s.components().stream()).toList();
    }

    static PayStructureVersionResponse.Component component(PayStructureVersionResponse v, ComponentKind kind) {
        return components(v).stream().filter(c -> c.kind() == kind).findFirst().orElseThrow();
    }

    static PayStructureVersionResponse.Component named(PayStructureVersionResponse v, String name) {
        return components(v).stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    static PayStructureVersionResponse.Component byId(PayStructureVersionResponse v, UUID componentId) {
        return components(v).stream().filter(c -> c.componentId().equals(componentId)).findFirst().orElseThrow();
    }

    static PayStructureVersionResponse.Section section(PayStructureVersionResponse v, PaySection code) {
        return v.sections().stream().filter(s -> s.code() == code).findFirst().orElseThrow();
    }

    static List<String> names(PayStructureVersionResponse v, PaySection code) {
        return section(v, code).components().stream().map(PayStructureVersionResponse.Component::name).toList();
    }

    static UUID category(PayStructureVersionResponse v, String code) {
        return v.statutoryCategories().stream().filter(s -> s.code().equals(code)).findFirst().orElseThrow()
                .statutoryCategoryId();
    }

    // ================================================================================================== the form

    /**
     * The component dialog's form, filled the way the screen fills it (same as
     * {@code PayStructureComponentIntegrationTest.Form}). Mutable and fluent, so a test reads like the admin's steps.
     */
    static final class Form {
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

        Form ceiling(Boolean newCeiling) {
            ceiling = newCeiling;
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
            return new ValidatePayComponentRequest(componentId, section, "c2", name, payslipName, method, value,
                    inside, min, max, wages, ticks, base, ceiling, paidWhen, startsAfter);
        }

        @Override
        public String toString() {
            return "Form[" + name + ", " + method + " " + value + ", base " + base + ", ticks " + ticks + "]";
        }

        private static BigDecimal dec(String text) {
            return text == null ? null : new BigDecimal(text);
        }
    }
}
