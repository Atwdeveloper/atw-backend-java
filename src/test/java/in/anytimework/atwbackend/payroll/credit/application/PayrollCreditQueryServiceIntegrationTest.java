package in.anytimework.atwbackend.payroll.credit.application;

import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the admin credit list's payroll-month filter and sort against the real {@code atw_test} schema (plan §18
 * AJ-17, AL-9). {@link PayrollCreditQueryServiceTest} mocks the criteria objects, so it cannot prove that
 * {@code payrollMonth} names the entity attribute mapped to {@code payroll_credit.payroll_month}; this does, for both
 * the filter and the sort. A random company id matches nothing on the shared database, so this proves the query is
 * valid SQL on PostgreSQL and maps back, never any count. Also the step 1i money states as a filter and a sort (the
 * status column holds the new names, so binding PENDING and RELEASED must run). Read-only, and {@code @Transactional}
 * anyway.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayrollCreditQueryServiceIntegrationTest {

    @Autowired
    private PayrollCreditQueryService queryService;

    @Test
    void list_byPayrollMonthAndWorkDate_sortedByPayrollMonth_runsOnTheRealSchema() {
        PayrollCreditSearchCriteria criteria = new PayrollCreditSearchCriteria(UUID.randomUUID(), null, null, null,
                null, null, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 31), YearMonth.of(2026, 10));

        PageResponse<PayrollCreditView> page = queryService.list(criteria,
                PageRequest.of(0, 20, Sort.by(Sort.Order.asc("payrollMonth"), Sort.Order.desc("creditDate"))));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
    }

    @Test
    void list_byTheNewMoneyStates_sortedByStatus_runsOnTheRealSchema() {
        PayrollCreditSearchCriteria criteria = new PayrollCreditSearchCriteria(UUID.randomUUID(), null, null, null,
                Set.of(PayrollCreditStatus.PENDING, PayrollCreditStatus.RELEASED), null, null, null,
                YearMonth.of(2026, 11));

        PageResponse<PayrollCreditView> page = queryService.list(criteria,
                PageRequest.of(0, 20, Sort.by(Sort.Order.asc("status"), Sort.Order.desc("creditDate"))));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
    }
}
