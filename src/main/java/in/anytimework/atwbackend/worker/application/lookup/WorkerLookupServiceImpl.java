package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.Address;
import in.anytimework.atwbackend.worker.domain.AddressType;
import in.anytimework.atwbackend.worker.domain.Worker;
import in.anytimework.atwbackend.worker.domain.WorkerAddress;
import in.anytimework.atwbackend.worker.domain.WorkerAddressRepository;
import in.anytimework.atwbackend.worker.domain.WorkerBankDetailRepository;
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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
class WorkerLookupServiceImpl implements WorkerLookupService {

    private final WorkerRepository workers;
    private final WorkerStatutoryDetailRepository statutoryDetails;
    private final WorkerAddressRepository addresses;
    private final GeographyLookupService geography;
    private final WorkerBankDetailRepository bankDetails;

    WorkerLookupServiceImpl(WorkerRepository workers, WorkerStatutoryDetailRepository statutoryDetails,
                            WorkerAddressRepository addresses, GeographyLookupService geography,
                            WorkerBankDetailRepository bankDetails) {
        this.workers = workers;
        this.statutoryDetails = statutoryDetails;
        this.addresses = addresses;
        this.geography = geography;
        this.bankDetails = bankDetails;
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
    public boolean isOnboarding(UUID workerId) {
        return workers.findById(workerId).map(worker -> worker.getStatus() == WorkerStatus.REGISTERED
                || worker.getStatus() == WorkerStatus.KYC_PENDING).orElse(false);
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

    /**
     * At most 4 queries regardless of how many address rows exist: the worker, both address rows in one
     * query, the referenced cities in one {@code WHERE id IN (...)} query, and the (small) state list -
     * the last two skipped entirely when no address references a city/state.
     */
    @Override
    public Optional<WorkerContactSummary> contactDetail(UUID workerId) {
        return workers.findById(workerId).map(worker -> {
            List<WorkerAddress> rows = addresses.findByWorkerIdIn(List.of(workerId));
            Map<UUID, String> cityNameById = cityNames(rows);
            Map<UUID, String> stateNameById = stateNames(rows);
            return new WorkerContactSummary(worker.getMobileNumber(), worker.getPersonalEmail(),
                    addressOfType(rows, AddressType.CURRENT, cityNameById, stateNameById),
                    addressOfType(rows, AddressType.PERMANENT, cityNameById, stateNameById));
        });
    }

    @Override
    public Optional<WorkerPayoutAccount> payoutAccount(UUID workerId) {
        if (workerId == null) {
            return Optional.empty();
        }
        // A soft-deleted worker's row is still found: worker_bank_detail has no soft-delete filter of its own, this
        // query never joins worker (whose filter hides deleted workers), and deleting a worker keeps the row.
        return bankDetails.findByWorkerId(workerId).map(d -> new WorkerPayoutAccount(workerId,
                d.getAccountHolderName(), d.getBankName(), d.getAccountNumber(), d.getIfscCode(), d.isVerified(),
                d.getVerifiedAt()));
    }

    private Map<UUID, String> cityNames(List<WorkerAddress> rows) {
        Set<UUID> cityIds = rows.stream().map(r -> r.getAddress().getCityId()).filter(Objects::nonNull).collect(Collectors.toSet());
        if (cityIds.isEmpty()) {
            return Map.of();
        }
        return geography.listCitiesByIds(cityIds).stream().collect(Collectors.toMap(CitySummary::id, CitySummary::name));
    }

    private Map<UUID, String> stateNames(List<WorkerAddress> rows) {
        Set<UUID> stateIds = rows.stream().map(r -> r.getAddress().getStateId()).filter(Objects::nonNull).collect(Collectors.toSet());
        if (stateIds.isEmpty()) {
            return Map.of();
        }
        return geography.listStates().stream().filter(s -> stateIds.contains(s.id()))
                .collect(Collectors.toMap(StateSummary::id, StateSummary::name));
    }

    /** Null-id guards matter: {@code Map.of()} (the empty case above) throws on {@code get(null)}, unlike a HashMap. */
    private static WorkerAddressSummary addressOfType(List<WorkerAddress> rows, AddressType type,
                                                      Map<UUID, String> cityNameById, Map<UUID, String> stateNameById) {
        return rows.stream().filter(r -> r.getAddressType() == type).findFirst().map(r -> {
            Address a = r.getAddress();
            return new WorkerAddressSummary(a.getLine1(), a.getLine2(),
                    a.getCityId() == null ? null : cityNameById.get(a.getCityId()),
                    a.getStateId() == null ? null : stateNameById.get(a.getStateId()),
                    a.getPincode());
        }).orElse(null);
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
