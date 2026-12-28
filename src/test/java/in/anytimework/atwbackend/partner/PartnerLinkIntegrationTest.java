package in.anytimework.atwbackend.partner;

// S4-PARKED import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommand;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerCompanyLinkService;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentService;
import in.anytimework.atwbackend.partner.application.PartnerKycService;
import in.anytimework.atwbackend.partner.application.PartnerLinkBulkResult;
import in.anytimework.atwbackend.partner.application.PartnerLinkBulkService;
import in.anytimework.atwbackend.partner.application.PartnerLinkView;
import in.anytimework.atwbackend.partner.application.PartnerSearchCriteria;
import in.anytimework.atwbackend.partner.application.PartnerService;
import in.anytimework.atwbackend.partner.application.PartnerStatusService;
import in.anytimework.atwbackend.partner.application.PartnerSummaryView;
import in.anytimework.atwbackend.partner.application.PartnerView;
import in.anytimework.atwbackend.partner.application.PartnerWorkerLinkService;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerLinkEndType;
import in.anytimework.atwbackend.partner.domain.PartnerLinkOrigin;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
// S4-PARKED import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Slice 3 against the real local Postgres (Flyway-migrated, so V94 itself is exercised). Proves what a Mockito
 * test cannot: V94's partial unique indexes and CHECK constraints reject bad rows even when the service is
 * bypassed, two admins racing on the same company or the same link end with exactly one winner, and the counts,
 * terminate guard and bulk actions agree with what is really stored.
 *
 * <p>The test database is shared and never rolled back: every company and worker here is created by this class
 * (random codes) and deleted afterwards together with its links. Partners stay, like in the other partner tests.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
// S4-PARKED @Import(FileStorageTestConfig.class)
class PartnerLinkIntegrationTest {

    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired
    private PartnerService partnerService;
    @Autowired
    private PartnerStatusService statusService;
    @Autowired
    private PartnerKycService kycService;
    // S4-PARKED @Autowired
    // S4-PARKED private PartnerDocumentService documentService;
    @Autowired
    private PartnerCommissionRuleService ruleService;
    @Autowired
    private PartnerCompanyLinkService companyLinks;
    @Autowired
    private PartnerWorkerLinkService workerLinks;
    @Autowired
    private PartnerLinkBulkService bulkLinks;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private UUID industryId;
    private final List<UUID> companies = new ArrayList<>();
    private final List<UUID> workers = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ruleService.makeDefault(ruleService.create(new CreatePartnerCommissionRuleCommand("Link IT default " + unique(),
                null, new BigDecimal("10.00"), new BigDecimal("10.00"), null)).id());
        industryId = UUID.randomUUID();
        jdbc.update("INSERT INTO industry (id, name, code) VALUES (?, ?, ?)", industryId,
                "Partner Link IT Industry " + unique(), "PLIT" + unique());
    }

    /** Links first (newest of a chain first, because of the RESTRICT self-reference), then the subjects. */
    @AfterEach
    void cleanUp() {
        for (UUID company : companies) {
            deleteChain("partner_company_link", "company_id", company);
            jdbc.update("DELETE FROM company WHERE id = ?", company);
        }
        for (UUID worker : workers) {
            deleteChain("partner_worker_link", "worker_id", worker);
            jdbc.update("DELETE FROM worker WHERE id = ?", worker);
        }
        jdbc.update("DELETE FROM industry WHERE id = ?", industryId);
    }

    private void deleteChain(String table, String subjectColumn, UUID subjectId) {
        int deleted;
        do {
            deleted = jdbc.update("DELETE FROM " + table + " l WHERE l." + subjectColumn + " = ? AND NOT EXISTS "
                    + "(SELECT 1 FROM " + table + " s WHERE s.previous_link_id = l.id)", subjectId);
        } while (deleted > 0);
    }

    // ---- test data helpers ---------------------------------------------------------------------------

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String digits(int count) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < count; i++) {
            value.append(RANDOM.nextInt(10));
        }
        return value.toString();
    }

    private static char letter() {
        return (char) ('A' + RANDOM.nextInt(26));
    }

    private PartnerView activePartner() {
        String pan = "" + letter() + letter() + letter() + 'P' + letter() + digits(4) + letter();
        PartnerView partner = partnerService.create(new CreatePartnerCommand("Link IT Partner " + unique(),
                LocalDate.of(1990, 5, 15), PartnerGender.MALE, null, "9" + digits(9),
                "partner-link-it-" + unique() + "@example.com", 3, (2 + RANDOM.nextInt(8)) + digits(11), pan, null,
                null));
        // S4-PARKED PartnerTestFiles.uploadKycDocuments(documentService, partner.id());
        kycService.verify(partner.id());
        statusService.updateStatus(partner.id(), PartnerStatus.ACTIVE, null);
        return partner;
    }

    /** A brand-new company: PENDING_VERIFICATION is the column default. */
    private UUID newCompany() {
        UUID id = UUID.randomUUID();
        String code = "PL" + unique();
        jdbc.update("INSERT INTO company (id, company_code, name, industry_id) VALUES (?, ?, ?, ?)", id, code,
                "Link IT Co " + code, industryId);
        companies.add(id);
        return id;
    }

    /** A brand-new worker: REGISTERED is the column default. */
    private UUID newWorker(String mobile) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO worker (id, worker_code, first_name, last_name, gender, mobile_number) "
                + "VALUES (?, ?, 'Link', 'Tester', 'MALE', ?)", id, "PL" + unique(), mobile);
        workers.add(id);
        return id;
    }

    private UUID newWorker() {
        return newWorker("8" + digits(9));
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private PartnerSummaryView summaryOf(PartnerView partner) {
        return partnerService.list(new PartnerSearchCriteria(null, partner.partnerCode(), null, null, null, null, null),
                PageRequest.of(0, 5)).content().getFirst();
    }

    // ---- the happy path ------------------------------------------------------------------------------

    @Test
    void onboardThenTransferTwice_keepsTheWholeChain_andTheCountsFollowTheCurrentHolder() {
        PartnerView a = activePartner();
        PartnerView b = activePartner();
        PartnerView c = activePartner();
        UUID company = newCompany();

        PartnerLinkView first = companyLinks.onboard(a.id(), company, "Met at the trade fair");
        PartnerLinkView second = companyLinks.transfer(first.id(), b.id(), "A moved city");
        PartnerLinkView third = companyLinks.transfer(second.id(), c.id(), "B left");

        assertThat(first.subject().name()).startsWith("Link IT Co PL");
        assertThat(third.previousLinkId()).isEqualTo(second.id());
        assertThat(second.previousLinkId()).isEqualTo(first.id());
        assertThat(companyLinks.history(company)).extracting(PartnerLinkView::id)
                .containsExactly(third.id(), second.id(), first.id());
        assertThat(companyLinks.history(company)).filteredOn(PartnerLinkView::current).singleElement()
                .satisfies(link -> assertThat(link.partner().id()).isEqualTo(c.id()));
        assertThat(companyLinks.history(company).get(2)).satisfies(closed -> {
            assertThat(closed.effectiveTo()).isEqualTo(today());
            assertThat(closed.endType()).isEqualTo(PartnerLinkEndType.TRANSFERRED);
            assertThat(closed.endReason()).isEqualTo("A moved city");
        });

        assertThat(partnerService.get(c.id()).currentCompanyLinks()).isEqualTo(1);
        assertThat(partnerService.get(a.id()).currentCompanyLinks()).isZero();
        assertThat(summaryOf(c).currentCompanyLinks()).isEqualTo(1);
        assertThat(summaryOf(b).currentCompanyLinks()).isZero();
        assertThat(companyLinks.listForPartner(a.id(), false, PageRequest.of(0, 10)).content()).hasSize(1);
        assertThat(companyLinks.listForPartner(a.id(), true, PageRequest.of(0, 10)).content()).isEmpty();
    }

    @Test
    void workerOnboarding_refusesTheMovedOnWorker_andThePartnerThemselves() {
        PartnerView partner = activePartner();
        UUID active = newWorker();
        jdbc.update("UPDATE worker SET status = 'ACTIVE' WHERE id = ?", active);
        assertThatThrownBy(() -> workerLinks.onboard(partner.id(), active, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("Only a new worker");

        UUID self = newWorker(partner.mobileNumber());
        assertThatThrownBy(() -> workerLinks.onboard(partner.id(), self, null))
                .isInstanceOf(BusinessRuleException.class).hasMessageStartingWith("A partner cannot onboard themselves");

        UUID fresh = newWorker();
        assertThat(workerLinks.onboard(partner.id(), fresh, "Labour camp").current()).isTrue();
        assertThat(partnerService.get(partner.id()).currentWorkerLinks()).isEqualTo(1);
    }

    // ---- the database enforces the rules even without the service ------------------------------------

    @Test
    void v94_rejectsASecondOnboarding_aSecondCurrentLink_andHalfClosedOrOrphanTransferRows() {
        PartnerView a = activePartner();
        PartnerView b = activePartner();
        UUID company = newCompany();
        PartnerLinkView link = companyLinks.onboard(a.id(), company, null);

        // A second ONBOARDING row for the same company (uq_partner_company_link_onboarding) - even closed.
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_company_link (id, partner_id, company_id, origin, "
                + "effective_from, effective_to, end_type, end_reason, ended_at, version) VALUES (?, ?, ?, "
                + "'ONBOARDING', ?, ?, 'ENDED', 'x', now(), 0)", UUID.randomUUID(), b.id(), company, today(), today()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A second CURRENT row (uq_partner_company_link_current).
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_company_link (id, partner_id, company_id, origin, "
                + "previous_link_id, effective_from, version) VALUES (?, ?, ?, 'TRANSFER', ?, ?, 0)",
                UUID.randomUUID(), b.id(), company, link.id(), today()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // A TRANSFER that points at nothing (chk origin/previous).
        UUID other = newCompany();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO partner_company_link (id, partner_id, company_id, origin, "
                + "effective_from, version) VALUES (?, ?, ?, 'TRANSFER', ?, 0)", UUID.randomUUID(), b.id(), other,
                today()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Closing only half-way (chk closed: end date without end type, reason and time).
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_company_link SET effective_to = ? WHERE id = ?",
                today(), link.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Ending before it started.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_company_link SET effective_to = ?, end_type = 'ENDED', "
                + "end_reason = 'x', ended_at = now() WHERE id = ?", today().minusDays(1), link.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // Deleting a partner who holds links is refused (RESTRICT).
        assertThatThrownBy(() -> jdbc.update("DELETE FROM partner WHERE id = ?", a.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- races -----------------------------------------------------------------------------------------

    /**
     * Two admins onboard the same new company for two different partners at the same moment. Both pass the
     * "already onboarded?" check before either commits; the partial unique index must still let only one through.
     */
    @Test
    void sameCompanyOnboardedTwiceAtOnce_exactlyOneSucceeds() throws Exception {
        PartnerView a = activePartner();
        PartnerView b = activePartner();
        UUID company = newCompany();

        int succeeded = race(() -> companyLinks.onboard(a.id(), company, null),
                () -> companyLinks.onboard(b.id(), company, null), ConflictException.class);

        assertThat(succeeded).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM partner_company_link WHERE company_id = ?", Long.class,
                company)).isEqualTo(1L);
    }

    /** Two admins transfer the same link to two different partners: the row lock makes the second one wait and fail. */
    @Test
    void sameLinkTransferredTwiceAtOnce_exactlyOneSucceeds_andTheChainStaysStraight() throws Exception {
        PartnerView a = activePartner();
        PartnerView b = activePartner();
        PartnerView c = activePartner();
        UUID worker = newWorker();
        PartnerLinkView link = workerLinks.onboard(a.id(), worker, null);

        int succeeded = race(() -> workerLinks.transfer(link.id(), b.id(), "x"),
                () -> workerLinks.transfer(link.id(), c.id(), "x"), BusinessRuleException.class);

        assertThat(succeeded).isEqualTo(1);
        assertThat(workerLinks.history(worker)).hasSize(2).filteredOn(PartnerLinkView::current).hasSize(1);
    }

    private int race(Callable<?> first, Callable<?> second, Class<? extends Exception> expectedLoserError)
            throws Exception {
        CountDownLatch startTogether = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<?>> outcomes = new ArrayList<>();
            for (Callable<?> action : List.of(first, second)) {
                outcomes.add(pool.submit(() -> {
                    startTogether.await();
                    return action.call();
                }));
            }
            startTogether.countDown();
            int succeeded = 0;
            for (Future<?> outcome : outcomes) {
                try {
                    outcome.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    // Both are answered with 409 / 422 by GlobalExceptionHandler.
                    assertThat(e.getCause()).isInstanceOfAny(expectedLoserError, DataIntegrityViolationException.class);
                }
            }
            return succeeded;
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- leaving: terminate guard, end-all, transfer-all ----------------------------------------------

    @Test
    void terminate_isBlockedWhileLinksAreOpen_endAllClosesThem_andTheSubjectsCanNeverBeOnboardedAgain() {
        PartnerView leaving = activePartner();
        PartnerView other = activePartner();
        UUID company = newCompany();
        UUID worker = newWorker();
        companyLinks.onboard(leaving.id(), company, null);
        workerLinks.onboard(leaving.id(), worker, null);

        assertThatThrownBy(() -> statusService.updateStatus(leaving.id(), PartnerStatus.TERMINATED, "Left ATW"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Transfer or end this partner's 1 current company link and 1 worker link before terminating.");

        PartnerLinkBulkResult result = bulkLinks.endAll(leaving.id(), "Left ATW");
        assertThat(result.succeeded()).isEqualTo(2);
        assertThat(result.failures()).isEmpty();
        assertThat(bulkLinks.endAll(leaving.id(), "again").succeeded()).isZero();

        assertThat(statusService.updateStatus(leaving.id(), PartnerStatus.TERMINATED, "Left ATW").status())
                .isEqualTo(PartnerStatus.TERMINATED);
        assertThatThrownBy(() -> companyLinks.onboard(other.id(), company, null)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> workerLinks.onboard(other.id(), worker, null)).isInstanceOf(ConflictException.class);
    }

    @Test
    void transferAll_movesEveryCurrentLink_toTheNewPartner_andIsSafeToRunAgain() {
        PartnerView from = activePartner();
        PartnerView to = activePartner();
        companyLinks.onboard(from.id(), newCompany(), null);
        companyLinks.onboard(from.id(), newCompany(), null);
        workerLinks.onboard(from.id(), newWorker(), null);

        PartnerLinkBulkResult result = bulkLinks.transferAll(from.id(), to.id(), "Region handover");

        assertThat(result.companyLinks()).isEqualTo(2);
        assertThat(result.workerLinks()).isEqualTo(1);
        assertThat(result.succeeded()).isEqualTo(3);
        assertThat(result.failures()).isEmpty();
        PartnerView after = partnerService.get(to.id());
        assertThat(after.currentCompanyLinks()).isEqualTo(2);
        assertThat(after.currentWorkerLinks()).isEqualTo(1);
        assertThat(companyLinks.listForPartner(to.id(), true, PageRequest.of(0, 10)).content())
                .allSatisfy(link -> {
                    assertThat(link.origin()).isEqualTo(PartnerLinkOrigin.TRANSFER);
                    assertThat(link.note()).isEqualTo("Region handover");
                });
        assertThat(bulkLinks.transferAll(from.id(), to.id(), "again").succeeded()).isZero();
    }
}
