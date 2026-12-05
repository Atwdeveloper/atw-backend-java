package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.Worker;
import in.anytimework.atwbackend.worker.domain.WorkerRepository;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetail;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetailRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for cross-module worker lookups (no Spring, no real DB) - specifically the full-name
 * composition mirrored from {@code WorkerDisplayLookupAdapter} (with/without a middle name), that
 * {@link WorkerStatus} flows through as the real enum rather than a parallel one, and that
 * {@code get}/{@code exists}/{@link WorkerLookupService#isActive} behave for every combination of
 * found/not-found/each status value.
 *
 * <p>A soft-deleted worker is not separately mockable from "not found" here: {@link Worker}'s own
 * {@code @SQLRestriction} is what makes {@code WorkerRepository} report both the same way (see that
 * entity's class-level Javadoc), so every "not found" case below doubles as the "soft-deleted" case the
 * real {@code WorkerRepository} would produce via that restriction.</p>
 */
class WorkerLookupServiceImplTest {

    private final WorkerRepository workers = mock(WorkerRepository.class);
    private final WorkerStatutoryDetailRepository statutoryDetails = mock(WorkerStatutoryDetailRepository.class);
    private final WorkerLookupServiceImpl service = new WorkerLookupServiceImpl(workers, statutoryDetails);

    // ---- get ----

    @Test
    void get_composesFullNameWithMiddleName_whenMiddleNamePresent() {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", "Kumari", "Verma");
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));

        WorkerSummary result = service.get(workerId);

        assertThat(result.fullName()).isEqualTo("Asha Kumari Verma");
        assertThat(result.workerCode()).isEqualTo(worker.getWorkerCode());
        assertThat(result.id()).isEqualTo(worker.getId());
        assertThat(result.status()).isEqualTo(WorkerStatus.REGISTERED);
    }

    @Test
    void get_composesFullNameWithoutMiddleName_whenMiddleNameNull() {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", null, "Verma");
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));

        assertThat(service.get(workerId).fullName()).isEqualTo("Asha Verma");
    }

    @Test
    void get_composesFullNameWithoutMiddleName_whenMiddleNameBlank() {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", "   ", "Verma");
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));

        assertThat(service.get(workerId).fullName()).isEqualTo("Asha Verma");
    }

    @Test
    void get_mapsRealWorkerStatusEnumValue_notJustTheDefault() {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", null, "Verma");
        worker.changeStatus(WorkerStatus.SUSPENDED, "Under investigation");
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));

        assertThat(service.get(workerId).status()).isEqualTo(WorkerStatus.SUSPENDED);
    }

    @Test
    void get_throwsResourceNotFoundException_whenWorkerDoesNotExistOrIsSoftDeleted() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(workerId)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ---- exists ----

    @Test
    void exists_true_whenWorkerExists() {
        UUID workerId = UUID.randomUUID();
        when(workers.existsById(workerId)).thenReturn(true);

        assertThat(service.exists(workerId)).isTrue();
    }

    @Test
    void exists_false_whenWorkerDoesNotExistOrIsSoftDeleted() {
        UUID workerId = UUID.randomUUID();
        when(workers.existsById(workerId)).thenReturn(false);

        assertThat(service.exists(workerId)).isFalse();
    }

    // ---- isActive ----

    @Test
    void isActive_true_whenStatusIsActive() {
        assertThat(isActiveFor(WorkerStatus.ACTIVE)).isTrue();
    }

    @Test
    void isActive_false_whenStatusIsRegistered() {
        assertThat(isActiveFor(WorkerStatus.REGISTERED)).isFalse();
    }

    @Test
    void isActive_false_whenStatusIsKycPending() {
        assertThat(isActiveFor(WorkerStatus.KYC_PENDING)).isFalse();
    }

    @Test
    void isActive_false_whenStatusIsInactive() {
        assertThat(isActiveFor(WorkerStatus.INACTIVE)).isFalse();
    }

    @Test
    void isActive_false_whenStatusIsSuspended() {
        assertThat(isActiveFor(WorkerStatus.SUSPENDED)).isFalse();
    }

    @Test
    void isActive_false_whenStatusIsBlacklisted() {
        assertThat(isActiveFor(WorkerStatus.BLACKLISTED)).isFalse();
    }

    @Test
    void isActive_false_whenWorkerDoesNotExistOrIsSoftDeleted() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.empty());

        assertThat(service.isActive(workerId)).isFalse();
    }

    // ---- statutoryDetail ----

    @Test
    void statutoryDetail_returnsBothNumbers_whenRowExists() {
        UUID workerId = UUID.randomUUID();
        WorkerStatutoryDetail detail = new WorkerStatutoryDetail(workerId);
        detail.updateUan("UAN123", "hash1");
        detail.updateEsic("ESIC456", "hash2");
        when(statutoryDetails.findByWorkerId(workerId)).thenReturn(Optional.of(detail));

        Optional<WorkerStatutorySummary> result = service.statutoryDetail(workerId);

        assertThat(result).isPresent();
        assertThat(result.get().uanNumber()).isEqualTo("UAN123");
        assertThat(result.get().esicNumber()).isEqualTo("ESIC456");
    }

    @Test
    void statutoryDetail_empty_whenNoRowOnFileAtAll() {
        UUID workerId = UUID.randomUUID();
        when(statutoryDetails.findByWorkerId(workerId)).thenReturn(Optional.empty());

        assertThat(service.statutoryDetail(workerId)).isEmpty();
    }

    private boolean isActiveFor(WorkerStatus status) {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", null, "Verma");
        worker.changeStatus(status, null);
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));
        return service.isActive(workerId);
    }

    private static Worker newWorker(String firstName, String middleName, String lastName) {
        return new Worker("WRK0000001", firstName, middleName, lastName, null, Gender.FEMALE,
                null, "9876543210", null, null, null);
    }
}
