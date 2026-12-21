package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.domain.Worker;
import in.anytimework.atwbackend.worker.domain.WorkerRepository;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetail;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetailRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
class WorkerLookupServiceImpl implements WorkerLookupService {

    private final WorkerRepository workers;
    private final WorkerStatutoryDetailRepository statutoryDetails;

    WorkerLookupServiceImpl(WorkerRepository workers, WorkerStatutoryDetailRepository statutoryDetails) {
        this.workers = workers;
        this.statutoryDetails = statutoryDetails;
    }

    @Override
    public WorkerSummary get(UUID workerId) {
        return workers.findById(workerId).map(WorkerLookupServiceImpl::toSummary)
                .orElseThrow(() -> new ResourceNotFoundException("Worker not found"));
    }

    @Override
    public boolean exists(UUID workerId) {
        return workers.existsById(workerId);
    }

    @Override
    public Map<UUID, WorkerSummary> getAll(Collection<UUID> workerIds) {
        if (workerIds.isEmpty()) {
            return Map.of();
        }
        return workers.findAllById(workerIds).stream()
                .collect(Collectors.toMap(Worker::getId, WorkerLookupServiceImpl::toSummary));
    }

    @Override
    public boolean isActive(UUID workerId) {
        return workers.findById(workerId).map(worker -> worker.getStatus() == WorkerStatus.ACTIVE).orElse(false);
    }

    @Override
    public Optional<WorkerStatutorySummary> statutoryDetail(UUID workerId) {
        return statutoryDetails.findByWorkerId(workerId)
                .map(d -> new WorkerStatutorySummary(d.getUanNumber(), d.getEsicNumber()));
    }

    @Override
    public WorkerPayrollProfile payrollProfile(UUID workerId) {
        // A soft-deleted worker is still found: payroll owes them for the days worked before the deletion.
        List<String> dateOfBirth = workers.findDateOfBirthTextIncludingDeleted(workerId);
        if (dateOfBirth.isEmpty()) {
            throw new ResourceNotFoundException("Worker not found");
        }
        List<Object[]> numbers = statutoryDetails.findNumbersOnFile(workerId);
        boolean hasUan = !numbers.isEmpty() && Boolean.TRUE.equals(numbers.get(0)[0]);
        boolean hasEsic = !numbers.isEmpty() && Boolean.TRUE.equals(numbers.get(0)[1]);
        String dob = dateOfBirth.get(0);
        return new WorkerPayrollProfile(workerId, dob == null || dob.isEmpty() ? null : LocalDate.parse(dob),
                hasUan, hasEsic);
    }

    @Override
    public Map<UUID, WorkerStatutorySummary> statutoryDetails(Collection<UUID> workerIds) {
        if (workerIds.isEmpty()) {
            return Map.of();
        }
        return statutoryDetails.findByWorkerIdIn(workerIds).stream()
                .collect(Collectors.toMap(WorkerStatutoryDetail::getWorkerId,
                        d -> new WorkerStatutorySummary(d.getUanNumber(), d.getEsicNumber())));
    }

    private static WorkerSummary toSummary(Worker worker) {
        return new WorkerSummary(worker.getId(), worker.getWorkerCode(), composeFullName(worker), worker.getStatus());
    }

    /**
     * Same first-[middle-]last composition {@code WorkerDisplayLookupAdapter} already uses for the
     * faceauth module's display needs - duplicated here rather than shared, since that adapter's own
     * mapper is a package-private method of a package-private class in the sibling
     * {@code worker.application} package (not reachable from here), and the rule is two lines; keep the
     * two in sync if it ever changes.
     */
    private static String composeFullName(Worker worker) {
        return worker.getMiddleName() == null || worker.getMiddleName().isBlank()
                ? worker.getFirstName() + " " + worker.getLastName()
                : worker.getFirstName() + " " + worker.getMiddleName() + " " + worker.getLastName();
    }
}
