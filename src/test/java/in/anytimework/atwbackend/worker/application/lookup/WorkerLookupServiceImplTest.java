package in.anytimework.atwbackend.worker.application.lookup;

import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.worker.domain.AddressType;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.Worker;
import in.anytimework.atwbackend.worker.domain.WorkerAddress;
import in.anytimework.atwbackend.worker.domain.WorkerAddressRepository;
import in.anytimework.atwbackend.worker.domain.WorkerBankDetail;
import in.anytimework.atwbackend.worker.domain.WorkerBankDetailRepository;
import in.anytimework.atwbackend.worker.domain.WorkerRepository;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetail;
import in.anytimework.atwbackend.worker.domain.WorkerStatutoryDetailRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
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
 *
 * <p>{@link WorkerLookupService#payoutAccount} is the opposite case: it reads only the bank row, never the worker, so a
 * soft-deleted worker's row is still found (wallet build D4). Its tests check that the worker repository is never
 * asked, that the row passes through as it is (the verified flag included), and that the record's {@code toString}
 * masks the details.</p>
 */
class WorkerLookupServiceImplTest {

    /** The bank row the payout tests use, as {@code WorkerBankDetailServiceTest} writes it. */
    private static final String HOLDER = "Ramesh Kumar";
    private static final String BANK = "SBI";
    private static final String ACCOUNT_NUMBER = "31234567890";
    private static final String IFSC = "SBIN0001234";

    private final WorkerRepository workers = mock(WorkerRepository.class);
    private final WorkerStatutoryDetailRepository statutoryDetails = mock(WorkerStatutoryDetailRepository.class);
    private final WorkerAddressRepository addresses = mock(WorkerAddressRepository.class);
    private final GeographyLookupService geography = mock(GeographyLookupService.class);
    private final WorkerBankDetailRepository bankDetails = mock(WorkerBankDetailRepository.class);
    private final WorkerLookupServiceImpl service = new WorkerLookupServiceImpl(workers, statutoryDetails, addresses,
            geography, bankDetails);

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

    // ---- contactDetail ----

    @Test
    void contactDetail_returnsMobileEmailAndBothAddressesWithCityStateNamesResolved() {
        UUID workerId = UUID.randomUUID();
        UUID haryanaId = UUID.randomUUID();
        UUID gurugramId = UUID.randomUUID();
        UUID upId = UUID.randomUUID();
        UUID lucknowId = UUID.randomUUID();
        Worker worker = new Worker("WRK0000001", "Asha", null, "Verma", null, Gender.FEMALE,
                null, "9876543210", "asha@example.com", null, null);
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));
        when(addresses.findByWorkerIdIn(List.of(workerId))).thenReturn(List.of(
                address(workerId, AddressType.CURRENT, "Worker Hostel", "Sector 18", haryanaId, gurugramId, "122001"),
                address(workerId, AddressType.PERMANENT, "12 Home Street", null, upId, lucknowId, "226001")));
        when(geography.listCitiesByIds(Set.of(gurugramId, lucknowId)))
                .thenReturn(List.of(new CitySummary(gurugramId, "Gurugram"), new CitySummary(lucknowId, "Lucknow")));
        when(geography.listStates()).thenReturn(List.of(new StateSummary(haryanaId, "Haryana", "HR"),
                new StateSummary(upId, "Uttar Pradesh", "UP"), new StateSummary(UUID.randomUUID(), "Unrelated", "XX")));

        WorkerContactSummary result = service.contactDetail(workerId).orElseThrow();

        assertThat(result.mobileNumber()).isEqualTo("9876543210");
        assertThat(result.email()).isEqualTo("asha@example.com");
        assertThat(result.currentAddress())
                .isEqualTo(new WorkerAddressSummary("Worker Hostel", "Sector 18", "Gurugram", "Haryana", "122001"));
        assertThat(result.permanentAddress())
                .isEqualTo(new WorkerAddressSummary("12 Home Street", null, "Lucknow", "Uttar Pradesh", "226001"));
    }

    @Test
    void contactDetail_nullAddressesAndNoGeographyCalls_whenNoAddressOnFile() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.of(newWorker("Asha", null, "Verma")));
        when(addresses.findByWorkerIdIn(List.of(workerId))).thenReturn(List.of());

        WorkerContactSummary result = service.contactDetail(workerId).orElseThrow();

        assertThat(result.mobileNumber()).isEqualTo("9876543210");
        assertThat(result.email()).isNull();
        assertThat(result.currentAddress()).isNull();
        assertThat(result.permanentAddress()).isNull();
        verifyNoInteractions(geography);
    }

    @Test
    void contactDetail_partiallyFilledAddress_withoutCityOrState_keepsOtherFieldsAndLeavesNamesNull() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.of(newWorker("Asha", null, "Verma")));
        when(addresses.findByWorkerIdIn(List.of(workerId))).thenReturn(List.of(
                address(workerId, AddressType.CURRENT, "Worker Hostel", null, null, null, "122001")));

        WorkerContactSummary result = service.contactDetail(workerId).orElseThrow();

        assertThat(result.currentAddress()).isEqualTo(new WorkerAddressSummary("Worker Hostel", null, null, null, "122001"));
        assertThat(result.permanentAddress()).isNull();
        verifyNoInteractions(geography);
    }

    @Test
    void contactDetail_empty_whenWorkerDoesNotExistOrIsSoftDeleted() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.empty());

        assertThat(service.contactDetail(workerId)).isEmpty();
        verifyNoInteractions(addresses, geography);
    }

    private static WorkerAddress address(UUID workerId, AddressType type, String line1, String line2,
                                         UUID stateId, UUID cityId, String pincode) {
        WorkerAddress address = new WorkerAddress(workerId, type);
        address.update(line1, line2, stateId, cityId, pincode);
        return address;
    }

    // ---- isOnboarding (partner onboarding gate) ----

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(WorkerStatus.class)
    void isOnboarding_trueOnlyWhileRegisteredOrKycPending(WorkerStatus status) {
        UUID workerId = UUID.randomUUID();
        Worker worker = newWorker("Asha", null, "Verma");
        worker.changeStatus(status, null);
        when(workers.findById(workerId)).thenReturn(Optional.of(worker));

        assertThat(service.isOnboarding(workerId))
                .isEqualTo(status == WorkerStatus.REGISTERED || status == WorkerStatus.KYC_PENDING);
    }

    @Test
    void isOnboarding_false_whenWorkerDoesNotExist() {
        UUID workerId = UUID.randomUUID();
        when(workers.findById(workerId)).thenReturn(Optional.empty());

        assertThat(service.isOnboarding(workerId)).isFalse();
    }

    // ---- payoutAccount (wallet withdrawals) ----

    @Test
    void payoutAccount_returnsTheBankRowAsItIs_whenOnFile() {
        UUID workerId = UUID.randomUUID();
        when(bankDetails.findByWorkerId(workerId)).thenReturn(Optional.of(bankRow(workerId)));

        assertThat(service.payoutAccount(workerId)).contains(new WorkerPayoutAccount(workerId, HOLDER, BANK,
                ACCOUNT_NUMBER, IFSC, false, null));
    }

    @Test
    void payoutAccount_empty_whenNoBankRowOnFile() {
        UUID workerId = UUID.randomUUID();
        when(bankDetails.findByWorkerId(workerId)).thenReturn(Optional.empty());

        assertThat(service.payoutAccount(workerId)).isEmpty();
    }

    @Test
    void payoutAccount_passesTheVerifiedFlagAndTimeThrough() {
        UUID workerId = UUID.randomUUID();
        Instant verifiedAt = Instant.parse("2026-12-01T05:30:00Z");
        WorkerBankDetail detail = bankRow(workerId);
        detail.markVerified(verifiedAt);
        when(bankDetails.findByWorkerId(workerId)).thenReturn(Optional.of(detail));

        WorkerPayoutAccount account = service.payoutAccount(workerId).orElseThrow();

        assertThat(account.verified()).isTrue();
        assertThat(account.verifiedAt()).isEqualTo(verifiedAt);
    }

    @Test
    void payoutAccount_notVerified_onceTheDetailsChangedAfterTheCheck() {
        UUID workerId = UUID.randomUUID();
        WorkerBankDetail detail = bankRow(workerId);
        detail.markVerified(Instant.parse("2026-12-01T05:30:00Z"));
        detail.update(HOLDER, BANK, "39999999999", IFSC);
        when(bankDetails.findByWorkerId(workerId)).thenReturn(Optional.of(detail));

        WorkerPayoutAccount account = service.payoutAccount(workerId).orElseThrow();

        assertThat(account.verified()).isFalse();
        assertThat(account.verifiedAt()).isNull();
        assertThat(account.accountNumber()).isEqualTo("39999999999");
    }

    /**
     * The worker repository is the one whose {@code @SQLRestriction} hides a soft-deleted worker. The payout read
     * never asks it, so a soft-deleted worker's bank row is found like anyone's (earned pay is never withheld).
     */
    @Test
    void payoutAccount_neverReadsTheWorker_soASoftDeletedWorkersRowIsStillFound() {
        UUID workerId = UUID.randomUUID();
        when(bankDetails.findByWorkerId(workerId)).thenReturn(Optional.of(bankRow(workerId)));

        assertThat(service.payoutAccount(workerId)).isPresent();
        verifyNoInteractions(workers);
    }

    @Test
    void payoutAccount_empty_forANullId_withoutAQuery() {
        assertThat(service.payoutAccount(null)).isEmpty();
        verifyNoInteractions(bankDetails, workers);
    }

    @Test
    void payoutAccount_toStringMasksTheDetails_asTheBankScreenDoes() {
        UUID workerId = UUID.randomUUID();
        WorkerPayoutAccount account = new WorkerPayoutAccount(workerId, HOLDER, BANK, ACCOUNT_NUMBER, IFSC, true,
                Instant.parse("2026-12-01T05:30:00Z"));

        String text = account.toString();

        assertThat(text).doesNotContain(ACCOUNT_NUMBER).doesNotContain(HOLDER).doesNotContain(IFSC);
        assertThat(text).contains("accountNumber=*******7890", "accountHolderName=********umar", "bankName=***",
                "ifscCode=SB*******34", "workerId=" + workerId, "verified=true");
    }

    @Test
    void payoutAccount_toStringKeepsMissingDetailsEmpty() {
        WorkerPayoutAccount account = new WorkerPayoutAccount(UUID.randomUUID(), null, null, null, null, false, null);

        assertThat(account.toString()).contains("accountNumber=null", "ifscCode=null", "verifiedAt=null");
    }

    /** A bank row as {@code WorkerBankDetailService.update} saves it: every field filled, not verified yet. */
    private static WorkerBankDetail bankRow(UUID workerId) {
        WorkerBankDetail detail = new WorkerBankDetail(workerId);
        detail.update(HOLDER, BANK, ACCOUNT_NUMBER, IFSC);
        return detail;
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
