package in.anytimework.atwbackend.payroll.credit.api.admin;

import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditQueryService;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditSearchCriteria;
import in.anytimework.atwbackend.payroll.credit.application.PayrollCreditView;
import in.anytimework.atwbackend.payroll.credit.domain.CreditType;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.credit.domain.ReleaseKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The admin credit list's {@code payrollMonth} (plan §18 AJ-17, AL-9): the query parameter is read as {@code yyyy-MM}
 * into the search criteria, a month that isn't one is a 400 naming the parameter (never a 500), and each credit is
 * written with its work date ({@code creditDate}) and its {@code payrollMonth} as {@code yyyy-MM}. Also the money state
 * of step 1i: {@code statuses} takes HELD, PENDING, RELEASED and FORFEITED, an old status value is a 400, and each
 * credit carries its {@code vacancyType}, {@code releaseKind} and {@code releasedAt} (no {@code payrollMonthCloseId}
 * any more). Runs the real Spring
 * MVC binding, JSON writing and exception handling against the controller with a mocked query service: no Spring
 * context and no security ({@code @PreAuthorize} is covered by {@code PayrollEngineAuthorizationIntegrationTest}).
 */
class AdminPayrollCreditControllerTest {

    private static final String LIST = ApiVersions.V1 + "/admin/payroll/credits";

    private final PayrollCreditQueryService queryService = mock(PayrollCreditQueryService.class);

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AdminPayrollCreditController(queryService))
            .setControllerAdvice(new GlobalExceptionHandler(
                    Clock.fixed(Instant.parse("2026-12-23T10:00:00Z"), ZoneOffset.UTC)))
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .build();

    /** A Daily 28 Nov 2026 day approved after November's full close, so paid in December; released at once. */
    private static PayrollCreditView lateNovemberDay() {
        return new PayrollCreditView(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), LocalDate.of(2026, 11, 28), YearMonth.of(2026, 12), CreditType.DAY,
                PayStructureType.DAILY, false, PayrollCreditStatus.RELEASED, new BigDecimal("800.000000"),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("800.000000"),
                BigDecimal.ZERO, false, null, ReleaseKind.AT_ONCE, Instant.parse("2026-12-04T03:45:00Z"), null,
                Instant.parse("2026-12-04T03:45:00Z"));
    }

    @Test
    void list_payrollMonthAndSort_areReadIntoTheQuery_andEachCreditShowsItsWorkDateAndPayrollMonth() throws Exception {
        when(queryService.list(any(), any())).thenReturn(new PageResponse<>(List.of(lateNovemberDay()), 0, 20, 1, 1,
                true, true));

        mvc.perform(get(LIST).param("payrollMonth", "2026-12").param("creditDateFrom", "2026-11-01")
                        .param("sort", "payrollMonth,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content[0].creditDate").value("2026-11-28"))
                .andExpect(jsonPath("$.data.content[0].payrollMonth").value("2026-12"))
                .andExpect(jsonPath("$.data.content[0].vacancyType").value("DAILY"))
                .andExpect(jsonPath("$.data.content[0].status").value("RELEASED"))
                .andExpect(jsonPath("$.data.content[0].releaseKind").value("AT_ONCE"))
                .andExpect(jsonPath("$.data.content[0].releasedAt").value("2026-12-04T03:45:00Z"))
                .andExpect(jsonPath("$.data.content[0].payrollMonthCloseId").doesNotExist());

        ArgumentCaptor<PayrollCreditSearchCriteria> criteria =
                ArgumentCaptor.forClass(PayrollCreditSearchCriteria.class);
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(queryService).list(criteria.capture(), pageable.capture());
        assertThat(criteria.getValue().payrollMonth()).isEqualTo(YearMonth.of(2026, 12));
        assertThat(criteria.getValue().creditDateFrom()).as("the work-date bound is a separate filter")
                .isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(criteria.getValue().creditDateTo()).isNull();
        Sort.Order order = pageable.getValue().getSort().getOrderFor("payrollMonth");
        assertThat(order).isNotNull();
        assertThat(order.getDirection()).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void list_withoutPayrollMonth_leavesItUnfiltered() throws Exception {
        when(queryService.list(any(), any())).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true, true));

        mvc.perform(get(LIST)).andExpect(status().isOk());

        ArgumentCaptor<PayrollCreditSearchCriteria> criteria =
                ArgumentCaptor.forClass(PayrollCreditSearchCriteria.class);
        verify(queryService).list(criteria.capture(), any());
        assertThat(criteria.getValue().payrollMonth()).isNull();
    }

    @Test
    void list_aMonthThatDoesNotExist_is400NamingTheParameter_andQueriesNothing() throws Exception {
        mvc.perform(get(LIST).param("payrollMonth", "2026-13"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'payrollMonth'"));

        verifyNoInteractions(queryService);
    }

    @Test
    void list_theNewStatuses_areReadIntoTheQuery() throws Exception {
        when(queryService.list(any(), any())).thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true, true));

        mvc.perform(get(LIST).param("statuses", "PENDING", "RELEASED")).andExpect(status().isOk());
        mvc.perform(get(LIST).param("statuses", "HELD,FORFEITED")).andExpect(status().isOk());

        ArgumentCaptor<PayrollCreditSearchCriteria> criteria =
                ArgumentCaptor.forClass(PayrollCreditSearchCriteria.class);
        verify(queryService, times(2)).list(criteria.capture(), any());
        assertThat(criteria.getAllValues().get(0).statuses())
                .containsExactlyInAnyOrder(PayrollCreditStatus.PENDING, PayrollCreditStatus.RELEASED);
        assertThat(criteria.getAllValues().get(1).statuses())
                .containsExactlyInAnyOrder(PayrollCreditStatus.HELD, PayrollCreditStatus.FORFEITED);
    }

    /** Breaking change of step 1i: the old statuses are gone, and asking for one is a 400, never an empty list. */
    @ParameterizedTest
    @ValueSource(strings = {"OPEN", "EARNINGS_CLOSED", "PENDING_WALLET_CREDIT"})
    void list_anOldStatus_is400NamingTheParameter_andQueriesNothing(String oldStatus) throws Exception {
        mvc.perform(get(LIST).param("statuses", oldStatus))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'statuses'"));

        verifyNoInteractions(queryService);
    }

    @Test
    void list_aFullDateAsThePayrollMonth_is400() throws Exception {
        mvc.perform(get(LIST).param("payrollMonth", "2026-12-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.message").value("Invalid value for parameter 'payrollMonth'"));

        verifyNoInteractions(queryService);
    }
}
