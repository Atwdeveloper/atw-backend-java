package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalance;
import in.anytimework.atwbackend.attendance.leave.domain.WorkerElBalanceRepository;
import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.worker.application.lookup.WorkerLookupService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Pure unit tests (no Spring context, no DB) for {@link WorkerElBalanceService}. */
class WorkerElBalanceServiceTest {

    private final WorkerElBalanceRepository balances = mock(WorkerElBalanceRepository.class);
    private final WorkerLookupService workerLookup = mock(WorkerLookupService.class);
    private final CompanyLookupService companyLookup = mock(CompanyLookupService.class);

    private final UUID workerId = UUID.randomUUID();
    private final UUID companyId = UUID.randomUUID();

    private WorkerElBalanceService service() {
        return new WorkerElBalanceService(balances, workerLookup, companyLookup);
    }

    @Test
    void get_whenNoBalanceRowExists_returnsZeroZero() {
        when(balances.findByWorkerIdAndCompanyId(workerId, companyId)).thenReturn(Optional.empty());

        WorkerElBalanceView view = service().get(workerId, companyId);

        assertThat(view.elDaysAccrued()).isEqualByComparingTo("0");
        assertThat(view.elDaysAvailable()).isEqualByComparingTo("0");
    }

    @Test
    void setAccruedDays_whenNegative_throwsValidationException() {
        assertThatThrownBy(() -> service().setAccruedDays(workerId, companyId, new BigDecimal("-1")))
                .isInstanceOf(ValidationException.class);
        verify(balances, never()).save(any());
    }

    @Test
    void setAccruedDays_whenWorkerUnknown_throwsValidationException() {
        when(workerLookup.exists(workerId)).thenReturn(false);

        assertThatThrownBy(() -> service().setAccruedDays(workerId, companyId, new BigDecimal("5")))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("worker");
    }

    @Test
    void setAccruedDays_whenCompanyUnknown_throwsValidationException() {
        when(workerLookup.exists(workerId)).thenReturn(true);
        when(companyLookup.exists(companyId)).thenReturn(false);

        assertThatThrownBy(() -> service().setAccruedDays(workerId, companyId, new BigDecimal("5")))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("company");
    }

    @Test
    void setAccruedDays_belowAlreadyUsed_throwsValidationException() {
        when(workerLookup.exists(workerId)).thenReturn(true);
        when(companyLookup.exists(companyId)).thenReturn(true);
        WorkerElBalance existing = new WorkerElBalance(workerId, companyId);
        existing.setAccruedDays(new BigDecimal("3"));
        existing.consume(new BigDecimal("2"));
        when(balances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service().setAccruedDays(workerId, companyId, new BigDecimal("1")))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("already used");
        verify(balances, never()).save(any());
    }

    @Test
    void setAccruedDays_happyPath_createsNewBalance() {
        when(workerLookup.exists(workerId)).thenReturn(true);
        when(companyLookup.exists(companyId)).thenReturn(true);
        when(balances.findByWorkerIdAndCompanyIdForUpdate(workerId, companyId)).thenReturn(Optional.empty());
        when(balances.save(any())).thenAnswer(inv -> inv.getArgument(0));

        WorkerElBalanceView view = service().setAccruedDays(workerId, companyId, new BigDecimal("12"));

        assertThat(view.elDaysAccrued()).isEqualByComparingTo("12");
        assertThat(view.elDaysAvailable()).isEqualByComparingTo("12");
    }
}
