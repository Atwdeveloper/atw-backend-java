package in.anytimework.atwbackend.company.application.lookup;

import in.anytimework.atwbackend.company.domain.Company;
import in.anytimework.atwbackend.company.domain.CompanyAddress;
import in.anytimework.atwbackend.company.domain.CompanyAddressRepository;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyRepository;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for cross-module company lookups (no Spring, no real DB) - specifically the additions
 * made for the vacancy module's real needs: gating on company status without leaking
 * {@link CompanyStatus} itself, a pure company_address_id ownership check, and validating that same
 * ownership while also resolving the address's stateId - all without a cross-module JPA relationship
 * into {@code CompanyAddress}.
 */
class CompanyLookupServiceImplTest {

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyAddressRepository companyAddresses = mock(CompanyAddressRepository.class);
    private final CompanyLookupServiceImpl service = new CompanyLookupServiceImpl(companies, companyAddresses);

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
}
