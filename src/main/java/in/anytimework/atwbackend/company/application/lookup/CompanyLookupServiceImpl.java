package in.anytimework.atwbackend.company.application.lookup;

import in.anytimework.atwbackend.company.domain.Company;
import in.anytimework.atwbackend.company.domain.CompanyAddressRepository;
import in.anytimework.atwbackend.company.domain.CompanyRepository;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.company.domain.CompanyUserRepository;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
class CompanyLookupServiceImpl implements CompanyLookupService {

    /** The most ids one IN list of the batch reads carries. */
    static final int IN_LIST_CHUNK = 1000;

    private final CompanyRepository companies;
    private final CompanyAddressRepository companyAddresses;
    private final CompanyUserRepository companyUsers;

    CompanyLookupServiceImpl(CompanyRepository companies, CompanyAddressRepository companyAddresses,
                             CompanyUserRepository companyUsers) {
        this.companies = companies;
        this.companyAddresses = companyAddresses;
        this.companyUsers = companyUsers;
    }

    @Override
    public CompanySummary get(UUID id) {
        return companies.findById(id).map(CompanyLookupServiceImpl::toSummary)
                .orElseThrow(() -> new ResourceNotFoundException("Company not found"));
    }

    @Override
    public Map<UUID, CompanySummary> getExisting(Collection<UUID> ids) {
        return companies.findAllById(ids).stream()
                .collect(Collectors.toMap(Company::getId, CompanyLookupServiceImpl::toSummary));
    }

    @Override
    public boolean exists(UUID id) {
        return companies.existsById(id);
    }

    @Override
    public boolean isActive(UUID companyId) {
        return companies.findById(companyId).map(company -> company.getStatus() == CompanyStatus.ACTIVE).orElse(false);
    }

    @Override
    public boolean isPendingVerification(UUID companyId) {
        return companies.findById(companyId)
                .map(company -> company.getStatus() == CompanyStatus.PENDING_VERIFICATION).orElse(false);
    }

    @Override
    public boolean addressBelongsToCompany(UUID companyId, UUID addressId) {
        return companyAddresses.existsByIdAndCompanyId(addressId, companyId);
    }

    @Override
    public Optional<UUID> addressStateIdIfBelongsToCompany(UUID companyId, UUID addressId) {
        return companyAddresses.findById(addressId)
                .filter(address -> address.getCompanyId().equals(companyId))
                .map(address -> address.getAddress().getStateId());
    }

    @Override
    public Map<UUID, CompanyNoticeContact> noticeContacts(Collection<UUID> companyIds) {
        List<UUID> ids = distinctIds(Objects.requireNonNull(companyIds, "companyIds"));
        Map<UUID, CompanyNoticeContact> contacts = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            // A company's owners come oldest first: the first one wins.
            for (CompanyUserRepository.OwnerContactRow row : companyUsers.findActiveOwnerContacts(chunk)) {
                contacts.putIfAbsent(row.getCompanyId(), new CompanyNoticeContact(row.getCompanyId(),
                        row.getCompanyName(), row.getOwnerName(), row.getOwnerEmail()));
            }
        }
        return contacts;
    }

    @Override
    public Map<UUID, UUID> addressStateIds(Collection<UUID> addressIds) {
        List<UUID> ids = distinctIds(Objects.requireNonNull(addressIds, "addressIds"));
        Map<UUID, UUID> stateIds = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_LIST_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(from + IN_LIST_CHUNK, ids.size()));
            for (CompanyAddressRepository.AddressStateRow row : companyAddresses.findStateIdsByIdIn(chunk)) {
                stateIds.put(row.getId(), row.getStateId());
            }
        }
        return stateIds;
    }

    private static List<UUID> distinctIds(Collection<UUID> ids) {
        return ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static CompanySummary toSummary(Company company) {
        return new CompanySummary(company.getId(), company.getCompanyCode(), company.getName(), company.getIndustryId());
    }
}
