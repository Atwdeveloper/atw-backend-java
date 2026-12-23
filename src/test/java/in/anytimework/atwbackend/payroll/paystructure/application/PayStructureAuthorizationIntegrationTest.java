package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.AddPayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentStatusRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivationCheckRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureOrderRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSwitchRowRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.TryPayStructureRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.UpdatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.ValidatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.CalculationMethod;
import in.anytimework.atwbackend.payroll.paystructure.domain.PaySection;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may call each of the 17 Pay Structure endpoints (design §8.1), as one table: the reads (#1-#4) and Try it
 * (#16) need {@code payroll.setup_view}; every draft write, Copy, the Activate check and Activate need a Super Admin.
 *
 * <p>Like {@code StatutoryAuthorizationIntegrationTest}, it calls the real, Spring-proxied controller under a
 * simulated JWT, so {@code @PreAuthorize} runs exactly as in production. An allowed call is proven by what the service
 * answers: the list and the form rules work, and every call about an unknown id is the service's 404 (never a 403).
 * Unknown ids also mean nothing is ever written. A second table sends each endpoint over HTTP with no token at all:
 * the filter chain answers 401 before any controller runs.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureAuthorizationIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/payroll/pay-structures";
    private static final UUID STRUCTURE = UUID.fromString("00000000-0000-0000-0000-00000000c201");
    private static final UUID OTHER_STRUCTURE = UUID.fromString("00000000-0000-0000-0000-00000000c202");
    private static final UUID VERSION = UUID.fromString("00000000-0000-0000-0000-00000000c203");
    private static final UUID COMPONENT = UUID.fromString("00000000-0000-0000-0000-00000000c204");
    private static final UUID CATEGORY = UUID.fromString("00000000-0000-0000-0000-00000000c205");
    private static final LocalDate A_DATE = LocalDate.of(2027, 1, 1);

    /** The endpoints that need only {@code payroll.setup_view}; every other one is Super Admin only. */
    private static final Set<Integer> SETUP_VIEW_ENDPOINTS = Set.of(1, 2, 3, 4, 16);

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private WebApplicationContext webApplicationContext;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    /** One endpoint: its §8.1 number, how to call the controller, and its HTTP method and path. */
    private record Endpoint(int no, String name, Function<AdminPayStructureController, ApiResponse<?>> call,
                            HttpMethod httpMethod, String path) {
        @Override
        public String toString() {
            return "#" + no + " " + name;
        }
    }

    private enum Role { SUPER_ADMIN, SETUP_VIEWER, NO_PAYROLL_PERMISSION, ANONYMOUS }

    /** What a call gives: a normal answer, the service's 404 with this text, or Spring Security's refusal. */
    private record Outcome(String kind, String message) {
        static final Outcome OK = new Outcome("OK", null);
        static final Outcome DENIED = new Outcome("DENIED (403)", null);

        static Outcome notFound(String message) {
            return new Outcome("NOT_FOUND (404)", message);
        }

        @Override
        public String toString() {
            return message == null ? kind : kind + " " + message;
        }
    }

    private static List<Endpoint> endpoints() {
        String s = BASE + "/" + STRUCTURE;
        return List.of(
                new Endpoint(1, "list", AdminPayStructureController::list, HttpMethod.GET, BASE),
                new Endpoint(2, "form rules", c -> c.formRules(PayStructureType.DAILY), HttpMethod.GET,
                        BASE + "/form-rules?vacancyType=DAILY"),
                new Endpoint(3, "versions", c -> c.versions(STRUCTURE), HttpMethod.GET, s + "/versions"),
                new Endpoint(4, "version", c -> c.version(STRUCTURE, VERSION), HttpMethod.GET,
                        s + "/versions/" + VERSION),
                new Endpoint(5, "start a draft", c -> c.startDraft(STRUCTURE, new PayStructureRevisionRequest(0L)),
                        HttpMethod.POST, s + "/draft"),
                new Endpoint(6, "copy from", c -> c.copyFrom(STRUCTURE, OTHER_STRUCTURE,
                        new PayStructureRevisionRequest(0L)), HttpMethod.POST,
                        s + "/draft/copy-from/" + OTHER_STRUCTURE),
                new Endpoint(7, "add a component", c -> c.addComponent(STRUCTURE, new AddPayComponentRequest(
                        PaySection.PAY_RATE_BREAKUP, 0L, "Shift Allowance", null, CalculationMethod.PCT_OF_PAY_RATE,
                        new BigDecimal("5"), null, null, null, null, List.of(), List.of(), null, null, null)),
                        HttpMethod.POST, s + "/draft/components"),
                new Endpoint(8, "edit a component", c -> c.updateComponent(STRUCTURE, COMPONENT,
                        new UpdatePayComponentRequest(0L, "Shift Allowance", null, CalculationMethod.PCT_OF_PAY_RATE,
                                new BigDecimal("5"), null, null, null, null, List.of(), List.of(), null, null, null)),
                        HttpMethod.PUT, s + "/draft/components/" + COMPONENT),
                new Endpoint(9, "validate a component", c -> c.validateComponent(STRUCTURE,
                        new ValidatePayComponentRequest(null, PaySection.PAY_RATE_BREAKUP, "auth", "Shift Allowance",
                                null, CalculationMethod.PCT_OF_PAY_RATE, new BigDecimal("5"), null, null, null, null,
                                List.of(), List.of(), null, null, null)),
                        HttpMethod.POST, s + "/draft/components/validate"),
                new Endpoint(10, "delete a component", c -> c.deleteComponent(STRUCTURE, COMPONENT, 0L),
                        HttpMethod.DELETE, s + "/draft/components/" + COMPONENT + "?expectedRevision=0"),
                new Endpoint(11, "order the allowances", c -> c.reorder(STRUCTURE,
                        new PayStructureOrderRequest(List.of(COMPONENT), 0L)), HttpMethod.PUT, s + "/draft/order"),
                new Endpoint(12, "switch row", c -> c.switchCategories(STRUCTURE, new PayStructureSwitchRowRequest(
                        List.of(new PayStructureSwitchRowRequest.Category(CATEGORY, true)), 0L)),
                        HttpMethod.PUT, s + "/draft/statutory-categories"),
                new Endpoint(13, "activation check", c -> c.activationCheck(STRUCTURE,
                        new PayStructureActivationCheckRequest(A_DATE)), HttpMethod.POST,
                        s + "/draft/activation-check"),
                new Endpoint(14, "activate", c -> c.activate(STRUCTURE,
                        new PayStructureActivateRequest(A_DATE, "Authorization test", 0L)), HttpMethod.POST,
                        s + "/draft/activate"),
                new Endpoint(15, "discard", c -> c.discard(STRUCTURE, 0L), HttpMethod.DELETE,
                        s + "/draft?expectedRevision=0"),
                new Endpoint(16, "try it", c -> c.tryIt(VERSION, new TryPayStructureRequest(new BigDecimal("500"),
                        null, new BigDecimal("283"), null, null, null, null, null, null, null, Map.of(), null, null)),
                        HttpMethod.POST, BASE + "/versions/" + VERSION + "/try"),
                new Endpoint(17, "make a component (in)active", c -> c.changeStatus(STRUCTURE, COMPONENT,
                        new PayComponentStatusRequest(false, 0L)), HttpMethod.PATCH,
                        s + "/draft/components/" + COMPONENT + "/status"));
    }

    /** What an allowed caller gets: the two reads that need no id work; every unknown id is the service's 404. */
    private static Outcome allowed(Endpoint e) {
        return switch (e.no()) {
            case 1, 2 -> Outcome.OK;
            case 16 -> Outcome.notFound(PayStructureQueryService.VERSION_NOT_FOUND);
            default -> Outcome.notFound(DraftGuard.STRUCTURE_NOT_FOUND);
        };
    }

    static Stream<Arguments> table() {
        List<Arguments> rows = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            rows.add(Arguments.of(e, Role.SUPER_ADMIN, allowed(e)));
            rows.add(Arguments.of(e, Role.SETUP_VIEWER,
                    SETUP_VIEW_ENDPOINTS.contains(e.no()) ? allowed(e) : Outcome.DENIED));
            rows.add(Arguments.of(e, Role.NO_PAYROLL_PERMISSION, Outcome.DENIED));
            rows.add(Arguments.of(e, Role.ANONYMOUS, Outcome.DENIED));
        }
        return rows.stream();
    }

    @ParameterizedTest(name = "{0} as {1}: {2}")
    @MethodSource("table")
    void eachEndpoint_eachRole(Endpoint endpoint, Role role, Outcome expected) {
        signIn(role);

        Throwable thrown = catchThrowable(() -> assertThat(endpoint.call().apply(controller).success()).isTrue());

        switch (expected.kind()) {
            case "OK" -> assertThat(thrown).as("%s as %s", endpoint, role).isNull();
            case "DENIED (403)" -> assertThat(thrown).as("%s as %s", endpoint, role)
                    .isInstanceOf(AccessDeniedException.class);
            default -> assertThat(thrown).as("%s as %s", endpoint, role)
                    .isInstanceOf(ResourceNotFoundException.class).hasMessage(expected.message());
        }
    }

    static Stream<Endpoint> allEndpoints() {
        return endpoints().stream();
    }

    /** Over HTTP with no token, the filter chain answers 401 (the JSON envelope) before the controller runs. */
    @ParameterizedTest(name = "{0} over HTTP with no token: 401")
    @MethodSource("allEndpoints")
    void eachEndpoint_overHttpWithNoToken_is401(Endpoint endpoint) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();

        mvc.perform(request(endpoint.httpMethod(), endpoint.path())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHENTICATED"));
    }

    /** This thread's SecurityContext for a role (cleared after each test); ANONYMOUS leaves it empty. */
    private void signIn(Role role) {
        SecurityContextHolder.clearContext();
        switch (role) {
            case SUPER_ADMIN -> authenticate(true, List.of(PayStructureTestClient.SUPER_ADMIN));
            case SETUP_VIEWER -> authenticate(false, List.of(PayStructureTestClient.SETUP_VIEW));
            case NO_PAYROLL_PERMISSION -> authenticate(false, List.of("admin_staff.view"));
            case ANONYMOUS -> {
                // no Authentication at all, as for a request that carried no token
            }
        }
    }

    private void authenticate(boolean superAdmin, List<String> authorities) {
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
    }
}
