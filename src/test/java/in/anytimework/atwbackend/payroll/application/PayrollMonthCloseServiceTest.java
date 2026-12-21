package in.anytimework.atwbackend.payroll.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCredit;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditRepository;
import in.anytimework.atwbackend.payroll.credit.domain.PayrollCreditStatus;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthClose;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollMonthCloseState;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pure unit tests for {@link PayrollMonthCloseService} - the Sec 9.2 two-step month-close state machine:
 * {@code OPEN -> EARNINGS_CLOSED -> FULLY_CLOSED}, each transition's credit-advancing side effect, and the
 * illegal-transition guards.
 *
 * <p>{@code save}/{@code findByIdForUpdate} are stubbed identity-agnostically (whatever was last saved is
 * what {@code findByIdForUpdate} returns, stamping an id the first time - Hibernate normally assigns this
 * on insert, see {@code BaseEntity}'s own Javadoc) rather than against one specific pre-built instance: the
 * service under test constructs its OWN fresh {@link PayrollMonthClose} internally on a first close, a
 * different object reference than anything a test could pre-stub by instance equality.</p>
 */
class PayrollMonthCloseServiceTest {

    private final PayrollMonthCloseRepository monthCloses = mock(PayrollMonthCloseRepository.class);
    private final PayrollCreditRepository payrollCredits = mock(PayrollCreditRepository.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-02-01T04:30:00Z"), ZoneOffset.UTC);
    private final AtomicReference<PayrollMonthClose> current = new AtomicReference<>();

    private final UUID companyId = UUID.randomUUID();
    private final YearMonth yearMonth = YearMonth.of(2026, 1);

    private PayrollMonthCloseService service() {
        when(monthCloses.save(any())).thenAnswer(inv -> {
            PayrollMonthClose m = inv.getArgument(0);
            if (m.getId() == null) {
                ReflectionTestUtils.setField(m, "id", UUID.randomUUID());
            }
            current.set(m);
            return m;
        });
        when(monthCloses.findByIdForUpdate(any())).thenAnswer(inv -> Optional.ofNullable(current.get()));
        return new PayrollMonthCloseService(monthCloses, payrollCredits, companyLookup, clock);
    }

    private void stubCompanyExists() {
        when(companyLookup.exists(companyId)).thenReturn(true);
    }

    /** Registers an ALREADY-EXISTING row for a test starting from a pre-existing state - stamps its id if not already set, and remembers it so {@code findByIdForUpdate} can return it even before any {@code save} inside the call under test. */
    private PayrollMonthClose existing(PayrollMonthClose monthClose) {
        if (monthClose.getId() == null) {
            ReflectionTestUtils.setField(monthClose, "id", UUID.randomUUID());
        }
        current.set(monthClose);
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))).thenReturn(Optional.of(monthClose));
        return monthClose;
    }

    // =================================================================================================
    // get
    // =================================================================================================

    @Test
    void get_noRowYet_throwsResourceNotFound() {
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().get(companyId, yearMonth)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void get_existingRow_returnsItsCurrentState() {
        existing(new PayrollMonthClose(companyId, yearMonth));

        PayrollMonthCloseView view = service().get(companyId, yearMonth);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.OPEN);
        assertThat(view.yearMonth()).isEqualTo(yearMonth);
    }

    // =================================================================================================
    // closeEarnings - Sec 9.2 stage 1.
    // =================================================================================================

    @Test
    void closeEarnings_firstTimeForThisCompanyAndMonth_createsTheRow_andAdvancesEveryOpenCredit() {
        stubCompanyExists();
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))).thenReturn(Optional.empty());

        PayrollCredit c1 = mock(PayrollCredit.class);
        PayrollCredit c2 = mock(PayrollCredit.class);
        when(payrollCredits.findByCompanyIdAndCreditDateBetweenAndStatus(
                companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth(), PayrollCreditStatus.OPEN))
                .thenReturn(List.of(c1, c2));

        PayrollMonthCloseView view = service().closeEarnings(companyId, yearMonth);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.EARNINGS_CLOSED);
        assertThat(view.creditsAdvanced()).isEqualTo(2);
        UUID monthCloseId = current.get().getId();
        assertThat(monthCloseId).isNotNull();
        verify(c1).markEarningsClosed(monthCloseId);
        verify(c2).markEarningsClosed(monthCloseId);
        verify(payrollCredits).saveAll(List.of(c1, c2));
    }

    @Test
    void closeEarnings_companyDoesNotExist_throwsResourceNotFound() {
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> service().closeEarnings(companyId, yearMonth)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void closeEarnings_monthAlreadyEarningsClosed_rejectsTheSecondAttempt() {
        stubCompanyExists();
        PayrollMonthClose monthClose = new PayrollMonthClose(companyId, yearMonth);
        monthClose.closeEarnings(Instant.parse("2026-02-01T00:00:00Z")); // already advanced once.
        existing(monthClose);

        assertThatThrownBy(() -> service().closeEarnings(companyId, yearMonth)).isInstanceOf(IllegalStateException.class);
    }

    // =================================================================================================
    // closeFully - Sec 9.2 stage 2.
    // =================================================================================================

    @Test
    void closeFully_afterEarningsClosed_advancesBothOpenAndEarningsClosedCredits() {
        stubCompanyExists();
        PayrollMonthClose monthClose = new PayrollMonthClose(companyId, yearMonth);
        monthClose.closeEarnings(Instant.parse("2026-02-01T00:00:00Z"));
        existing(monthClose);

        PayrollCredit remaining = mock(PayrollCredit.class);
        when(payrollCredits.findByCompanyIdAndCreditDateBetweenAndStatusIn(companyId, yearMonth.atDay(1), yearMonth.atEndOfMonth(),
                List.of(PayrollCreditStatus.OPEN, PayrollCreditStatus.EARNINGS_CLOSED)))
                .thenReturn(List.of(remaining));

        PayrollMonthCloseView view = service().closeFully(companyId, yearMonth);

        assertThat(view.state()).isEqualTo(PayrollMonthCloseState.FULLY_CLOSED);
        assertThat(view.creditsAdvanced()).isEqualTo(1);
        verify(remaining).markFullyClosed(monthClose.getId());
    }

    @Test
    void closeFully_whileStillOpen_isRejected_earningsMustCloseFirst() {
        stubCompanyExists();
        existing(new PayrollMonthClose(companyId, yearMonth)); // still OPEN.

        assertThatThrownBy(() -> service().closeFully(companyId, yearMonth)).isInstanceOf(IllegalStateException.class);
    }

    // =================================================================================================
    // recordChallanDetails - Sec 9.4, always a manual entry.
    // =================================================================================================

    @Test
    void recordChallanDetails_allFieldsNull_isRejected() {
        assertThatThrownBy(() -> service().recordChallanDetails(companyId, yearMonth, null, null, null))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void recordChallanDetails_noMonthCloseRowYet_throwsResourceNotFound() {
        when(monthCloses.findByCompanyIdAndPeriodMonth(companyId, yearMonth.atDay(1))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().recordChallanDetails(companyId, yearMonth, "TRRN1", null, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void recordChallanDetails_happyPath_updatesAndReturnsTheRow() {
        existing(new PayrollMonthClose(companyId, yearMonth));
        LocalDate filedAt = LocalDate.of(2026, 2, 3);

        PayrollMonthCloseView view = service().recordChallanDetails(companyId, yearMonth, "TRRN123", "CHALLAN456", filedAt);

        assertThat(view.trrn()).isEqualTo("TRRN123");
        assertThat(view.challanNumber()).isEqualTo("CHALLAN456");
        assertThat(view.challanFiledAt()).isEqualTo(filedAt);
    }
}
