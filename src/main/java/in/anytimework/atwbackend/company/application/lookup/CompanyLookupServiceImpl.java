package in.anytimework.atwbackend.company.application.lookup;

import in.anytimework.atwbackend.company.domain.Company;
import in.anytimework.atwbackend.company.domain.CompanyAddressRepository;
import in.anytimework.atwbackend.company.domain.CompanyRepository;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
class CompanyLookupServiceImpl implements CompanyLookupService {

    private final CompanyRepository companies;
    private final CompanyAddressRepository companyAddresses;

    CompanyLookupServiceImpl(CompanyRepository companies, CompanyAddressRepository companyAddresses) {
        this.companies = companies;
        this.companyAddresses = companyAddresses;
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
    public boolean addressBelongsToCompany(UUID companyId, UUID addressId) {
        return companyAddresses.existsByIdAndCompanyId(addressId, companyId);
    }

    @Override
    public Optional<UUID> addressStateIdIfBelongsToCompany(UUID companyId, UUID addressId) {
        return companyAddresses.findById(addressId)
                .filter(address -> address.getCompanyId().equals(companyId))
                .map(address -> address.getAddress().getStateId());
    }

    private static CompanySummary toSummary(Company company) {
        return new CompanySummary(company.getId(), company.getCompanyCode(), company.getName(), company.getIndustryId());
    }
}
