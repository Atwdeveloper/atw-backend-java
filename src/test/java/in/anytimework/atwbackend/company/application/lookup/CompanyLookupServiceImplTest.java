package in.anytimework.atwbackend.company.application.lookup;

import in.anytimework.atwbackend.company.domain.Company;
import in.anytimework.atwbackend.company.domain.CompanyAddress;
import in.anytimework.atwbackend.company.domain.CompanyAddressRepository;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyRepository;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.company.domain.CompanyUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for cross-module company lookups (no Spring, no real DB) - specifically the additions
 * made for the vacancy module's real needs: gating on company status without leaking
 * {@link CompanyStatus} itself, a pure company_address_id ownership check, and validating that same
 * ownership while also resolving the address's stateId - all without a cross-module JPA relationship
 * into {@code CompanyAddress}.
 *
 * <p>Also the two batch reads payroll's change notices and impact previews use (payroll redesign step 2d): how
 * {@code noticeContacts} and {@code addressStateIds} turn the query rows into a map and split the ids into IN lists.
 * Which companies, owners and addresses qualify is decided by the queries themselves, so
 * {@code CompanyLookupServiceImplIntegrationTest} proves that against the real database.</p>
 */
class CompanyLookupServiceImplTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyAddressRepository companyAddresses = mock(CompanyAddressRepository.class);
    private final CompanyUserRepository companyUsers = mock(CompanyUserRepository.class);
    private final CompanyLookupServiceImpl service = new CompanyLookupServiceImpl(companies, companyAddresses,
            companyUsers);

    // ---- isActive ----

    @Test
    void isActive_true_whenCompanyExistsAndIsActive() {
        UUID companyId = UUID.randomUUID();
        Company company = new Company("CMP0000001", "Acme", UUID.randomUUID(), null, null, null, null);
        company.changeStatus(CompanyStatus.ACTIVE, null);
        when(companies.findById(companyId)).thenReturn(Optional.of(company));

        assertThat(service.isActive(companyId)).isTrue();
    }

    @Test
    void isActive_false_whenCompanyExistsButNotActive() {
        UUID companyId = UUID.randomUUID();
        // Starts PENDING_VERIFICATION by construction - never moved to ACTIVE.
        Company company = new Company("CMP0000002", "Acme", UUID.randomUUID(), null, null, null, null);
        when(companies.findById(companyId)).thenReturn(Optional.of(company));

        assertThat(service.isActive(companyId)).isFalse();
    }

    @Test
    void isActive_false_whenCompanyDoesNotExist() {
        UUID companyId = UUID.randomUUID();
        when(companies.findById(companyId)).thenReturn(Optional.empty());

        assertThat(service.isActive(companyId)).isFalse();
    }

    // ---- isPendingVerification (partner onboarding gate) ----

    @Test
    void isPendingVerification_trueOnlyForANewCompany_falseOnceItMovedOn_orIsMissing() {
        UUID fresh = UUID.randomUUID();
        when(companies.findById(fresh)).thenReturn(Optional.of(
                new Company("CMP0000003", "Acme", UUID.randomUUID(), null, null, null, null)));
        assertThat(service.isPendingVerification(fresh)).isTrue();

        for (CompanyStatus status : List.of(CompanyStatus.ACTIVE, CompanyStatus.REJECTED)) {
            UUID id = UUID.randomUUID();
            Company company = new Company("CMP0000004", "Acme", UUID.randomUUID(), null, null, null, null);
            company.changeStatus(status, "r");
            when(companies.findById(id)).thenReturn(Optional.of(company));
            assertThat(service.isPendingVerification(id)).as(status.name()).isFalse();
        }

        UUID missing = UUID.randomUUID();
        when(companies.findById(missing)).thenReturn(Optional.empty());
        assertThat(service.isPendingVerification(missing)).isFalse();
    }

    // ---- addressBelongsToCompany ----

    @Test
    void addressBelongsToCompany_true_whenAddressBelongsToCompany() {
        UUID companyId = UUID.randomUUID();
        UUID addressId = UUID.randomUUID();
        when(companyAddresses.existsByIdAndCompanyId(addressId, companyId)).thenReturn(true);

        assertThat(service.addressBelongsToCompany(companyId, addressId)).isTrue();
    }

    @Test
    void addressBelongsToCompany_false_whenAddressBelongsToAnotherCompanyOrDoesNotExist() {
        UUID companyId = UUID.randomUUID();
        UUID addressId = UUID.randomUUID();
        when(companyAddresses.existsByIdAndCompanyId(addressId, companyId)).thenReturn(false);

        assertThat(service.addressBelongsToCompany(companyId, addressId)).isFalse();
    }

    // ---- addressStateIdIfBelongsToCompany ----

    @Test
    void addressStateIdIfBelongsToCompany_returnsStateId_whenAddressBelongsToCompany() {
        UUID companyId = UUID.randomUUID();
        UUID addressId = UUID.randomUUID();
        UUID stateId = UUID.randomUUID();
        CompanyAddress address = new CompanyAddress(companyId, CompanyAddressType.REGISTERED_OFFICE, true);
        address.update("Line 1", null, stateId, null, null);
        when(companyAddresses.findById(addressId)).thenReturn(Optional.of(address));

        Optional<UUID> result = service.addressStateIdIfBelongsToCompany(companyId, addressId);

        assertThat(result).contains(stateId);
    }

    @Test
    void addressStateIdIfBelongsToCompany_empty_whenAddressBelongsToAnotherCompany() {
        UUID addressId = UUID.randomUUID();
        CompanyAddress address = new CompanyAddress(UUID.randomUUID(), CompanyAddressType.REGISTERED_OFFICE, true);
        address.update("Line 1", null, UUID.randomUUID(), null, null);
        when(companyAddresses.findById(addressId)).thenReturn(Optional.of(address));

        Optional<UUID> result = service.addressStateIdIfBelongsToCompany(UUID.randomUUID(), addressId);

        assertThat(result).isEmpty();
    }

    @Test
    void addressStateIdIfBelongsToCompany_empty_whenAddressDoesNotExist() {
        UUID addressId = UUID.randomUUID();
        when(companyAddresses.findById(addressId)).thenReturn(Optional.empty());

        Optional<UUID> result = service.addressStateIdIfBelongsToCompany(UUID.randomUUID(), addressId);

        assertThat(result).isEmpty();
    }

    // ---- getExisting ----

    @Test
    void getExisting_omitsAnyIdThatDoesNotResolve_insteadOfThrowing() {
        UUID foundId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        Company company = new Company("CMP0000001", "Acme", UUID.randomUUID(), null, null, null, null);
        ReflectionTestUtils.setField(company, "id", foundId);
        when(companies.findAllById(List.of(foundId, missingId))).thenReturn(List.of(company));

        Map<UUID, CompanySummary> result = service.getExisting(List.of(foundId, missingId));

        assertThat(result).hasSize(1);
        assertThat(result.get(foundId).name()).isEqualTo("Acme");
        assertThat(result).doesNotContainKey(missingId);
    }

    @Test
    void getExisting_returnsEmptyMap_whenNoneExist() {
        UUID id = UUID.randomUUID();
        when(companies.findAllById(List.of(id))).thenReturn(List.of());

        Map<UUID, CompanySummary> result = service.getExisting(List.of(id));

        assertThat(result).isEmpty();
    }

    // ---- noticeContacts ----

    @Test
    void noticeContacts_mapsEachCompanysOwnerRow_keepingTheFirstRowOfACompany() {
        UUID companyId = UUID.randomUUID();
        UUID noOwnerId = UUID.randomUUID();
        // The query returns a company's owners oldest first.
        when(companyUsers.findActiveOwnerContacts(List.of(companyId, noOwnerId))).thenReturn(List.of(
                new OwnerRow(companyId, "Acme", "First Owner", "first@example.com"),
                new OwnerRow(companyId, "Acme", "Later Owner", "later@example.com")));

        Map<UUID, CompanyNoticeContact> result = service.noticeContacts(List.of(companyId, noOwnerId));

        assertThat(result).containsOnly(entry(companyId,
                new CompanyNoticeContact(companyId, "Acme", "First Owner", "first@example.com")));
    }

    @Test
    void noticeContacts_asksInListsOfAtMost1000DistinctIds_andNothingForNoIds() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 1001; i++) {
            ids.add(UUID.randomUUID());
        }
        List<UUID> withARepeatAndANull = new ArrayList<>(ids);
        withARepeatAndANull.add(ids.get(0));
        withARepeatAndANull.add(null);
        when(companyUsers.findActiveOwnerContacts(anyCollection())).thenReturn(List.of());

        assertThat(service.noticeContacts(withARepeatAndANull)).isEmpty();
        assertThat(service.noticeContacts(List.of())).isEmpty();

        verify(companyUsers).findActiveOwnerContacts(ids.subList(0, 1000));
        verify(companyUsers).findActiveOwnerContacts(List.of(ids.get(1000)));
        verifyNoMoreInteractions(companyUsers);
    }

    // ---- addressStateIds ----

    @Test
    void addressStateIds_mapsEachRowsAddressToItsState() {
        UUID addressId = UUID.randomUUID();
        UUID stateId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        when(companyAddresses.findStateIdsByIdIn(List.of(addressId, missingId)))
                .thenReturn(List.of(new StateRow(addressId, stateId)));

        Map<UUID, UUID> result = service.addressStateIds(List.of(addressId, missingId));

        assertThat(result).containsOnly(entry(addressId, stateId));
    }

    @Test
    void addressStateIds_asksNothingForNoIds() {
        assertThat(service.addressStateIds(List.of())).isEmpty();

        verifyNoInteractions(companyAddresses);
    }

    /** One row of the owner contacts query, as the repository returns it. */
    private record OwnerRow(UUID companyId, String companyName, String ownerName, String ownerEmail)
            implements CompanyUserRepository.OwnerContactRow {

        @Override
        public UUID getCompanyId() {
            return companyId;
        }

        @Override
        public String getCompanyName() {
            return companyName;
        }

        @Override
        public String getOwnerName() {
            return ownerName;
        }

        @Override
        public String getOwnerEmail() {
            return ownerEmail;
        }
    }

    /** One row of the address state query, as the repository returns it. */
    private record StateRow(UUID id, UUID stateId) implements CompanyAddressRepository.AddressStateRow {

        @Override
        public UUID getId() {
            return id;
        }

        @Override
        public UUID getStateId() {
            return stateId;
        }
    }
}
