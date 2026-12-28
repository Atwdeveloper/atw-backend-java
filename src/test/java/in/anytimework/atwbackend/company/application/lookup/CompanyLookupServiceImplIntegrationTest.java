package in.anytimework.atwbackend.company.application.lookup;

import in.anytimework.atwbackend.company.application.CompanyAddressInput;
import in.anytimework.atwbackend.company.application.CompanyAddressService;
import in.anytimework.atwbackend.company.application.CompanyService;
import in.anytimework.atwbackend.company.application.CompanyView;
import in.anytimework.atwbackend.company.application.CreateCompanyCommand;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.company.domain.CompanyUser;
import in.anytimework.atwbackend.company.domain.CompanyUserRepository;
import in.anytimework.atwbackend.company.domain.CompanyUserRole;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * The two batch reads payroll's change notices and change impact previews use (payroll redesign step 2d), against
 * the real database. {@link CompanyLookupService#noticeContacts} keeps only an ACTIVE company, not deleted, whose
 * OWNER login is ACTIVE and not deleted (the earliest created, should a company have two);
 * {@link CompanyLookupService#addressStateIds} keeps only an address that exists, is not deleted and has a state. Both
 * read more than 1,000 ids in several IN lists. {@code CompanyLookupServiceImplTest} covers the mapping with mocks; the
 * filters live in the queries, so they are proven here.
 *
 * <p>Companies are created through {@link CompanyService} (each with its owner) and addresses through
 * {@link CompanyAddressService}; plain SQL then sets only what no service does on its own: an ACTIVE company marked
 * deleted, an owner disabled or deleted while the company stays ACTIVE, an owner's creation time. Each test deletes
 * its companies afterwards (their users and addresses go with them: ON DELETE CASCADE); nothing here publishes an
 * event.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CompanyLookupServiceImplIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(CompanyLookupServiceImplIntegrationTest.class);

    @Autowired
    private CompanyLookupService lookup;
    @Autowired
    private CompanyService companyService;
    @Autowired
    private CompanyAddressService companyAddressService;
    @Autowired
    private CompanyUserRepository companyUsers;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbc;

    private UUID industryId;
    /** A seeded state with a city: every company's registered office is there. */
    private UUID stateId;
    private UUID cityId;
    /** Any other seeded state. */
    private UUID otherStateId;

    /** The companies the current test created; {@link #deleteTheTestsCompanies()} deletes them and forgets them. */
    private final List<UUID> companyIds = new ArrayList<>();

    // ================================================================================================ lifecycle

    @BeforeAll
    void createMasterData() {
        industryId = industryService.create(new CreateIndustryRequest("Notice Contact IT Industry " + unique())).id();
        StateSummary state = geography.listStates().stream()
                .filter(s -> !geography.listCities(s.id()).isEmpty())
                .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
        stateId = state.id();
        cityId = geography.listCities(stateId).get(0).id();
        otherStateId = geography.listStates().stream().map(StateSummary::id).filter(id -> !id.equals(stateId))
                .findFirst().orElseThrow(() -> new IllegalStateException("Need two seeded states"));
    }

    /**
     * Deletes the companies the current test created. A change notice another test's change sent in the background
     * may name one of them, so its recipient rows go first; anything still referenced elsewhere is only logged.
     */
    @AfterEach
    void deleteTheTestsCompanies() {
        try {
            for (UUID companyId : companyIds) {
                bestEffort("DELETE FROM payroll_change_notice_recipient WHERE company_id = ?", companyId);
                bestEffort("DELETE FROM company WHERE id = ?", companyId);
            }
        } finally {
            companyIds.clear();
        }
    }

    @AfterAll
    void deleteMasterData() {
        if (industryId != null) {
            bestEffort("DELETE FROM industry WHERE id = ?", industryId);
        }
    }

    // ========================================================================================== noticeContacts

    /**
     * Only an ACTIVE company with an ACTIVE OWNER login, neither deleted, gets a contact: its name and the owner's
     * name and email. A company still pending verification, an ACTIVE company marked deleted, one whose owner is
     * disabled or deleted, one with only a STAFF login left, and an unknown id are all left out, never an error. More
     * than 1,000 ids are read in several IN lists.
     */
    @Test
    void noticeContacts_onlyForActiveCompaniesWithAnActiveOwner() {
        CompanyView active = company(true);
        CompanyView pending = company(false);
        CompanyView deleted = company(true);
        jdbc.update("UPDATE company SET deleted_at = now() WHERE id = ?", deleted.id());
        CompanyView ownerDisabled = company(true);
        jdbc.update("UPDATE company_user SET status = 'DISABLED' WHERE company_id = ?", ownerDisabled.id());
        CompanyView ownerDeleted = company(true);
        jdbc.update("UPDATE company_user SET deleted_at = now() WHERE company_id = ?", ownerDeleted.id());
        CompanyView staffOnly = company(true);
        jdbc.update("UPDATE company_user SET deleted_at = now() WHERE company_id = ?", staffOnly.id());
        companyUsers.save(new CompanyUser(staffOnly.id(), CompanyUserRole.STAFF, "Staff " + unique(),
                "staff-" + unique() + "@example.com", null, passwordEncoder.encode("Whatever@123")));

        Map<UUID, CompanyNoticeContact> contacts = lookup.noticeContacts(List.of(active.id(), pending.id(),
                deleted.id(), ownerDisabled.id(), ownerDeleted.id(), staffOnly.id(), active.id(), UUID.randomUUID()));

        assertThat(contacts).containsOnly(entry(active.id(), new CompanyNoticeContact(active.id(), active.name(),
                active.owner().name(), active.owner().email())));
        List<UUID> manyIds = Stream.concat(Stream.generate(UUID::randomUUID).limit(1000), Stream.of(active.id()))
                .toList();
        assertThat(lookup.noticeContacts(manyIds)).as("the company is in the second IN list")
                .containsOnlyKeys(active.id());
        assertThat(lookup.noticeContacts(List.of())).isEmpty();
    }

    /**
     * Should a company ever have two ACTIVE owners, the earliest created is the contact: the creation time decides,
     * not the order the rows were saved in.
     */
    @Test
    void noticeContacts_useTheEarliestCreatedOwner_whenACompanyHasTwo() {
        CompanyView company = company(true);
        CompanyUser earlier = companyUsers.save(new CompanyUser(company.id(), CompanyUserRole.OWNER,
                "Earlier Owner " + unique(), "earlier-owner-" + unique() + "@example.com", null,
                passwordEncoder.encode("Whatever@123")));
        jdbc.update("UPDATE company_user SET created_at = created_at - INTERVAL '1 day' WHERE id = ?",
                earlier.getId());

        Map<UUID, CompanyNoticeContact> contacts = lookup.noticeContacts(List.of(company.id()));

        assertThat(contacts).containsOnly(entry(company.id(), new CompanyNoticeContact(company.id(), company.name(),
                earlier.getName(), earlier.getEmail())));
    }

    // ========================================================================================= addressStateIds

    /**
     * Each existing address with a state maps to that state; an address without a state, a deleted one and an
     * unknown id are left out. More than 1,000 ids are read in several IN lists.
     */
    @Test
    void addressStateIds_onlyForExistingAddressesWithAState() {
        CompanyView company = company(true);
        UUID office = company.addresses().get(0).id();
        UUID branch = companyAddressService.add(company.id(), new CompanyAddressInput(CompanyAddressType.BRANCH,
                false, "2 Branch Road", null, otherStateId, null, null)).id();
        UUID noState = companyAddressService.add(company.id(), new CompanyAddressInput(CompanyAddressType.BRANCH,
                false, "3 No State Lane", null, null, null, null)).id();
        UUID closed = companyAddressService.add(company.id(), new CompanyAddressInput(CompanyAddressType.BRANCH,
                false, "4 Closed Street", null, stateId, null, null)).id();
        companyAddressService.delete(company.id(), closed);

        Map<UUID, UUID> states = lookup.addressStateIds(List.of(office, branch, noState, closed, UUID.randomUUID()));

        assertThat(states).containsOnly(entry(office, stateId), entry(branch, otherStateId));
        List<UUID> manyIds = Stream.concat(Stream.generate(UUID::randomUUID).limit(1000), Stream.of(branch))
                .toList();
        assertThat(lookup.addressStateIds(manyIds)).as("the address is in the second IN list")
                .containsOnly(entry(branch, otherStateId));
        assertThat(lookup.addressStateIds(List.of())).isEmpty();
    }

    // ================================================================================================= fixture

    /**
     * A new company (its owner is created with it) with its registered office in {@link #stateId}, moved to ACTIVE
     * when {@code active}; otherwise it stays pending verification, with its owner's login ACTIVE.
     */
    private CompanyView company(boolean active) {
        CompanyView company = companyService.create(new CreateCompanyCommand("Notice Contact IT Co " + unique(),
                industryId, null, null, List.of(new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                "1 Notice Street", null, stateId, cityId, "302001")), "Owner " + unique(),
                "owner-" + unique() + "@example.com", null));
        companyIds.add(company.id());
        if (active) {
            companyService.updateStatus(company.id(), CompanyStatus.ACTIVE, "Notice contact integration test company");
        }
        return company;
    }

    // ================================================================================================= helpers

    private void bestEffort(String sql, UUID id) {
        try {
            jdbc.update(sql, id);
        } catch (RuntimeException e) {
            log.warn("Test clean-up left a row behind ({} with {}): {}", sql, id, e.getMessage());
        }
    }

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
