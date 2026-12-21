package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminVacancyPayTermsController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.VacancyCostPreviewRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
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
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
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
 * Who may call the three vacancy pay-terms endpoints (payroll redesign step 1e): all three need {@code vacancy.view},
 * the permission of the vacancy screens that use them; {@code payroll.setup_view} alone is not enough.
 *
 * <p>Same shape as {@link PayStructureAuthorizationIntegrationTest}: the real, Spring-proxied controller under a
 * simulated JWT. An allowed call is proven by what the service answers: the pay options work, a preview for an unknown
 * designation is the service's 422, and pay terms for an unknown vacancy are its 404 (never a 403). Nothing is written.
 * A second table sends each endpoint over HTTP with no token: the filter chain answers 401.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class VacancyPayTermsAuthorizationIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/payroll";
    private static final UUID VACANCY = UUID.fromString("00000000-0000-0000-0000-00000000c301");

    @Autowired
    private AdminVacancyPayTermsController controller;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private WebApplicationContext webApplicationContext;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private record Endpoint(String name, Function<AdminVacancyPayTermsController, ApiResponse<?>> call,
                            HttpMethod httpMethod, String path, Class<? extends Throwable> allowedRefusal,
                            String allowedMessage) {
        @Override
        public String toString() {
            return name;
        }
    }

    private enum Role { SUPER_ADMIN, VACANCY_VIEWER, PAYROLL_SETUP_VIEWER_ONLY, ANONYMOUS }

    private static VacancyCostPreviewRequest previewForUnknownDesignation() {
        return new VacancyCostPreviewRequest(PayStructureType.DAILY, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), new BigDecimal("1000.00"), LocalTime.of(9, 0), LocalTime.of(18, 0), 30, true,
                Set.of(), false, List.of(), null, null);
    }

    private static List<Endpoint> endpoints() {
        return List.of(
                new Endpoint("pay options", c -> c.payOptions(PayStructureType.DAILY), HttpMethod.GET,
                        BASE + "/pay-options?vacancyType=DAILY", null, null),
                new Endpoint("cost preview", c -> c.costPreview(previewForUnknownDesignation()), HttpMethod.POST,
                        BASE + "/cost-preview", BusinessRuleException.class, "Unknown designation."),
                new Endpoint("pay terms", c -> c.payTerms(VACANCY), HttpMethod.GET,
                        BASE + "/vacancies/" + VACANCY + "/pay-terms", ResourceNotFoundException.class,
                        VacancyPayTermsServiceImpl.NO_PAY_TERMS));
    }

    static Stream<Arguments> table() {
        List<Arguments> rows = new ArrayList<>();
        for (Endpoint e : endpoints()) {
            rows.add(Arguments.of(e, Role.SUPER_ADMIN, true));
            rows.add(Arguments.of(e, Role.VACANCY_VIEWER, true));
            rows.add(Arguments.of(e, Role.PAYROLL_SETUP_VIEWER_ONLY, false));
            rows.add(Arguments.of(e, Role.ANONYMOUS, false));
        }
        return rows.stream();
    }

    @ParameterizedTest(name = "{0} as {1}: allowed = {2}")
    @MethodSource("table")
    void eachEndpoint_eachRole(Endpoint endpoint, Role role, boolean allowed) {
        signIn(role);

        Throwable thrown = catchThrowable(() -> assertThat(endpoint.call().apply(controller).success()).isTrue());

        if (!allowed) {
            assertThat(thrown).as("%s as %s", endpoint, role).isInstanceOf(AccessDeniedException.class);
        } else if (endpoint.allowedRefusal() == null) {
            assertThat(thrown).as("%s as %s", endpoint, role).isNull();
        } else {
            assertThat(thrown).as("%s as %s", endpoint, role).isInstanceOf(endpoint.allowedRefusal())
                    .hasMessage(endpoint.allowedMessage());
        }
    }

    static Stream<Endpoint> allEndpoints() {
        return endpoints().stream();
    }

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

    private void signIn(Role role) {
        SecurityContextHolder.clearContext();
        switch (role) {
            case SUPER_ADMIN -> authenticate(true, List.of(PayStructureTestClient.SUPER_ADMIN));
            case VACANCY_VIEWER -> authenticate(false, List.of("vacancy.view"));
            case PAYROLL_SETUP_VIEWER_ONLY -> authenticate(false, List.of(PayStructureTestClient.SETUP_VIEW));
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
