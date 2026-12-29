package in.anytimework.atwbackend.payroll.api.admin;

import in.anytimework.atwbackend.payroll.application.MonthReleaseAllView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseService;
import in.anytimework.atwbackend.payroll.application.PayrollMonthCloseView;
import in.anytimework.atwbackend.payroll.application.PayrollMonthOverviewRowView;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.payroll.monthend.application.MonthFiguresStatus;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.BulkActionFailure;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.GlobalExceptionHandler;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorType;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The month-close endpoints after step 1i (plan §18 AJ-20, AR-4 to AR-7, AR-12): the month overview's query
 * parameters, the all-companies release's route (never read as a company id), the acting admin passed to every
 * action, the JSON the frontend reads ({@code changed}, {@code creditsReleased}, the actors as {@code {id, name,
 * userType}}, the Pending / Released totals; no {@code creditsAdvanced} any more), and the error mapping (400 for a bad
 * month or state and for a sorted overview, 422 for a business rule). Runs the real Spring MVC binding, JSON writing
 * and exception handling against the controller with a mocked service: no Spring context and no security
 * ({@code @PreAuthorize} is covered by {@code PayrollEngineAuthorizationIntegrationTest}).
 */
class AdminPayrollMonthCloseControllerTest {

    private static final String BASE = ApiVersions.V1 + "/admin/payroll/month-close";
    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final Instant RELEASED_AT = Instant.parse("2027-01-01T18:30:00Z");

    private final PayrollMonthCloseService service = mock(PayrollMonthCloseService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final UUID adminId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new AdminPayrollMonthCloseController(service, currentAdmin))
            .setControllerAdvice(new GlobalExceptionHandler(
                    Clock.fixed(Instant.parse("2027-01-05T10:00:00Z"), ZoneOffset.UTC)))
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .build();

    /** December of the company, released by the admin: ₹150.02 still Pending (a stray), ₹12.34 Released. */
    private PayrollMonthCloseView releasedDecember(boolean changed, int creditsReleased) {
        return new PayrollMonthCloseView(UUID.randomUUID(), companyId, DECEMBER,
                PayrollMonthCloseState.EARNINGS_CLOSED, RELEASED_AT, new ActorRef(adminId, "Asha Verma",
                ActorType.ADMIN), null, null, null, null, null, new BigDecimal("150.02"), new BigDecimal("12.34"), 2,
                changed, creditsReleased, MonthFiguresStatus.PROVISIONAL, null);
    }

    // ======================================================================================== overview

    @Test
    void overview_readsTheMonthStateAndPage_andWritesEachCompanyRow() throws Exception {
        PayrollMonthOverviewRowView row = new PayrollMonthOverviewRowView(companyId, "Acme Foods",
                PayrollMonthCloseState.EARNINGS_CLOSED, RELEASED_AT, ActorRef.SYSTEM, null, new BigDecimal("0.00"),
                new BigDecimal("12.34"), 0);
        when(service.list(any(), any(), any())).thenReturn(new PageResponse<>(List.of(row), 1, 5, 6, 2, false,
                true));

        mvc.perform(get(BASE).param("yearMonth", "2026-12").param("state", "EARNINGS_CLOSED")
                        .param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].companyId").value(companyId.toString()))
                .andExpect(jsonPath("$.data.content[0].companyName").value("Acme Foods"))
                .andExpect(jsonPath("$.data.content[0].state").value("EARNINGS_CLOSED"))
                .andExpect(jsonPath("$.data.content[0].earningsClosedAt").value("2027-01-01T18:30:00Z"))
                .andExpect(jsonPath("$.data.content[0].earningsClosedBy.name").value("System"))
                .andExpect(jsonPath("$.data.content[0].earningsClosedBy.userType").value("SYSTEM"))
                .andExpect(jsonPath("$.data.content[0].pendingNet").value(0.0))
                .andExpect(jsonPath("$.data.content[0].releasedNet").value(12.34))
                .andExpect(jsonPath("$.data.content[0].pendingCredits").value(0))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(5))
                .andExpect(jsonPath("$.data.totalElements").value(6));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(service).list(eq(DECEMBER), eq(PayrollMonthCloseState.EARNINGS_CLOSED), pageable.capture());
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageable.getValue().getPageSize()).isEqualTo(5);
        assertThat(pageable.getValue().getSort().isSorted()).as("the order is the query's").isFalse();
    }

    @Test
    void overview_withoutAState_readsEveryCompany() throws Exception {
        when(service.list(any(), any(), any())).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true, true));

        mvc.perform(get(BASE).param("yearMonth", "2026-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty());

        verify(service).list(eq(DECEMBER), eq(null), any());
    }

    /** A sort reaches the service, which refuses it: the 400 carries its text. */
    @Test
    void overview_sorted_isA400WithTheServicesText() throws Exception {
        String refused = "The month overview has a fixed order (most Pending first) and can't be sorted.";
        when(service.list(any(), any(), any())).thenThrow(new ValidationException(refused));

        mvc.perform(get(BASE).param("yearMonth", "2026-12").param("sort", "companyName,asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value(refused));

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(service).list(eq(DECEMBER), eq(null), pageable.capture());
        assertThat(pageable.getValue().getSort()).isEqualTo(Sort.by(Sort.Direction.ASC, "companyName"));
    }

    @Test
    void overview_withoutAMonth_isA400NamingTheParameter() throws Exception {
        mvc.perform(get(BASE))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Missing parameter 'yearMonth'"));
        verifyNoInteractions(service);
    }

    @Test
    void overview_aMonthThatIsntOne_orAnOldState_isA400NamingTheParameter() throws Exception {
        mvc.perform(get(BASE).param("yearMonth", "2026-13"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'yearMonth'"));
        mvc.perform(get(BASE).param("yearMonth", "2026-12").param("state", "PENDING_WALLET_CREDIT"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'state'"));
        verifyNoInteractions(service);
    }

    // ================================================================================ month and actions

    @Test
    void get_writesTheMonthWithItsTotals() throws Exception {
        when(service.get(companyId, DECEMBER)).thenReturn(releasedDecember(false, 0));

        mvc.perform(get(BASE + "/" + companyId + "/2026-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.companyId").value(companyId.toString()))
                .andExpect(jsonPath("$.data.yearMonth").value("2026-12"))
                .andExpect(jsonPath("$.data.state").value("EARNINGS_CLOSED"))
                .andExpect(jsonPath("$.data.pendingNet").value(150.02))
                .andExpect(jsonPath("$.data.releasedNet").value(12.34))
                .andExpect(jsonPath("$.data.pendingCredits").value(2))
                .andExpect(jsonPath("$.data.changed").value(false))
                .andExpect(jsonPath("$.data.creditsReleased").value(0));
        verifyNoInteractions(currentAdmin);
    }

    /** "Release last month" for one company, by the signed-in admin. */
    @Test
    void release_passesTheSignedInAdmin_andWritesWhatChanged() throws Exception {
        when(currentAdmin.requireId()).thenReturn(adminId);
        when(service.closeEarnings(companyId, DECEMBER, adminId)).thenReturn(releasedDecember(true, 7));

        mvc.perform(post(BASE + "/" + companyId + "/2026-12/close-earnings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.creditsReleased").value(7))
                .andExpect(jsonPath("$.data.earningsClosedAt").value("2027-01-01T18:30:00Z"))
                .andExpect(jsonPath("$.data.earningsClosedBy.id").value(adminId.toString()))
                .andExpect(jsonPath("$.data.earningsClosedBy.name").value("Asha Verma"))
                .andExpect(jsonPath("$.data.earningsClosedBy.userType").value("ADMIN"))
                .andExpect(jsonPath("$.data.creditsAdvanced").doesNotExist())
                .andExpect(jsonPath("$.data.payrollMonthCloseId").doesNotExist());
        verify(service).closeEarnings(companyId, DECEMBER, adminId);
    }

    /**
     * {@code /all-companies/...} could also match {@code /{companyId}/...}; Spring picks the literal route, so the
     * all-companies release runs, by the signed-in admin, and no single-company release is attempted.
     */
    @Test
    void releaseForAllCompanies_takesItsOwnRoute_andWritesTheCountsAndFailures() throws Exception {
        UUID failed = UUID.randomUUID();
        when(currentAdmin.requireId()).thenReturn(adminId);
        when(service.closeEarningsForAllCompanies(DECEMBER, adminId)).thenReturn(new MonthReleaseAllView(DECEMBER,
                3, 1, 42, List.of(new BulkActionFailure(failed, "Unexpected error; see the server log."))));

        mvc.perform(post(BASE + "/all-companies/2026-12/close-earnings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.yearMonth").value("2026-12"))
                .andExpect(jsonPath("$.data.companiesReleased").value(3))
                .andExpect(jsonPath("$.data.companiesAlreadyReleased").value(1))
                .andExpect(jsonPath("$.data.creditsReleased").value(42))
                .andExpect(jsonPath("$.data.failures[0].id").value(failed.toString()))
                .andExpect(jsonPath("$.data.failures[0].reason").value("Unexpected error; see the server log."));
        verify(service, never()).closeEarnings(any(), any(), any());
    }

    @Test
    void releaseForAllCompanies_ofAMonthThatHasntEnded_isA422() throws Exception {
        String notEnded = "January 2027 hasn't ended yet, so it can't be released or closed. It can be released "
                + "from 1 Feb 2027.";
        when(currentAdmin.requireId()).thenReturn(adminId);
        when(service.closeEarningsForAllCompanies(YearMonth.of(2027, 1), adminId))
                .thenThrow(new BusinessRuleException(notEnded));

        mvc.perform(post(BASE + "/all-companies/2027-01/close-earnings"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.error.message").value(notEnded));
    }

    @Test
    void closeFully_passesTheSignedInAdmin_andABusinessRuleIsA422WithItsText() throws Exception {
        String beforeBillingDay = "December 2026 can't be fully closed before its billing day, 5 Jan 2027: until "
                + "then companies can still approve its attendance, and on billing day the system approves what is "
                + "left.";
        when(currentAdmin.requireId()).thenReturn(adminId);
        when(service.closeFully(companyId, DECEMBER, adminId)).thenThrow(new BusinessRuleException(beforeBillingDay));

        mvc.perform(post(BASE + "/" + companyId + "/2026-12/close-fully"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.error.message").value(beforeBillingDay));
    }

    @Test
    void anAction_onAMonthThatIsntOne_isA400_beforeTheService() throws Exception {
        mvc.perform(post(BASE + "/" + companyId + "/2026-13/close-earnings"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'yearMonth'"));
        mvc.perform(post(BASE + "/not-a-company/2026-12/close-fully"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'companyId'"));
        verifyNoInteractions(service);
    }

    @Test
    void challanDetails_areReadFromTheBody() throws Exception {
        when(service.recordChallanDetails(companyId, DECEMBER, "TRRN1", null, LocalDate.of(2027, 1, 12)))
                .thenReturn(releasedDecember(false, 0));

        mvc.perform(post(BASE + "/" + companyId + "/2026-12/challan-details").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trrn\":\"TRRN1\",\"challanFiledAt\":\"2027-01-12\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("EARNINGS_CLOSED"));
        verify(service).recordChallanDetails(companyId, DECEMBER, "TRRN1", null, LocalDate.of(2027, 1, 12));
    }
}
