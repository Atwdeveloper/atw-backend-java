package in.anytimework.atwbackend.partner;

// S4-PARKED import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;
import in.anytimework.atwbackend.partner.application.AssignPartnerRuleCommand;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommand;
import in.anytimework.atwbackend.partner.application.CreatePartnerCommissionRuleCommand;
import in.anytimework.atwbackend.partner.application.PartnerAddressInput;
import in.anytimework.atwbackend.partner.application.PartnerAddressService;
import in.anytimework.atwbackend.partner.application.PartnerAddressView;
import in.anytimework.atwbackend.partner.application.PartnerBankDetailService;
import in.anytimework.atwbackend.partner.application.PartnerBankDetailView;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleService;
import in.anytimework.atwbackend.partner.application.PartnerCommissionRuleView;
// S4-PARKED import in.anytimework.atwbackend.partner.application.PartnerDocumentService;
import in.anytimework.atwbackend.partner.application.PartnerKycService;
import in.anytimework.atwbackend.partner.application.PartnerRuleApplyResult;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentService;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentState;
import in.anytimework.atwbackend.partner.application.PartnerRuleAssignmentView;
import in.anytimework.atwbackend.partner.application.PartnerRuleImpactView;
import in.anytimework.atwbackend.partner.application.PartnerSearchCriteria;
import in.anytimework.atwbackend.partner.application.PartnerService;
import in.anytimework.atwbackend.partner.application.PartnerStatusHistoryView;
import in.anytimework.atwbackend.partner.application.PartnerStatusService;
import in.anytimework.atwbackend.partner.application.PartnerSummaryView;
import in.anytimework.atwbackend.partner.application.PartnerView;
import in.anytimework.atwbackend.partner.application.UpdatePartnerBankDetailCommand;
import in.anytimework.atwbackend.partner.application.UpdatePartnerCommand;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
import in.anytimework.atwbackend.partner.domain.PartnerGender;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
// S4-PARKED import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
 * Slice 2 against the real local Postgres (Flyway-migrated, so V92 itself is exercised). Proves what a Mockito
 * test cannot: Aadhaar/PAN/account numbers really are ciphertext on disk, V92's unique indexes and CHECK
 * constraints really reject bad rows even when the service is bypassed, and the effective-dated rule queries
 * (preview, apply, timeline) really agree with each other.
 *
 * <p>The test database is shared and never rolled back, so every value that must be unique is random, every
 * test makes its own default rule first, and the one test that touches every partner uses a random far-future
 * date and deletes its rows afterwards.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
// S4-PARKED @Import(FileStorageTestConfig.class)
class PartnerIntegrationTest {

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
    private PartnerBankDetailService bankDetailService;
    @Autowired
    private PartnerAddressService addressService;
    @Autowired
    private PartnerRuleAssignmentService assignmentService;
    @Autowired
    private PartnerCommissionRuleService ruleService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private PartnerKycRepository kycs;
    @Autowired
    private PartnerIdentityNumberHasher hasher;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    private PartnerCommissionRuleView defaultRule;

    @BeforeEach
    void makeOwnDefaultRule() {
        defaultRule = ruleService.makeDefault(newRule("IT partner default").id());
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

    private static String randomMobile() {
        return "9" + digits(9);
    }

    private static String randomEmail() {
        return "partner-it-" + unique() + "@example.com";
    }

    private static String randomAadhaar() {
        return (2 + RANDOM.nextInt(8)) + digits(11);
    }

    /** An individual's PAN: the 4th letter is P. */
    private static String randomPan() {
        return "" + letter() + letter() + letter() + 'P' + letter() + digits(4) + letter();
    }

    private PartnerCommissionRuleView newRule(String label) {
        return ruleService.create(new CreatePartnerCommissionRuleCommand(label + " " + unique(), null,
                new BigDecimal("10.00"), new BigDecimal("10.00"), null));
    }

    private static CreatePartnerCommand aCommand(String mobile, String email, String aadhaar, String pan,
                                                 PartnerAddressInput permanentAddress) {
        return new CreatePartnerCommand("IT Partner " + unique(), LocalDate.of(1990, 5, 15), PartnerGender.MALE, null,
                mobile, email, 3, aadhaar, pan, permanentAddress, null);
    }

    private PartnerView registerPartner() {
        return partnerService.create(aCommand(randomMobile(), randomEmail(), randomAadhaar(), randomPan(), null));
    }

    private void approve(UUID partnerId) {
        // S4-PARKED PartnerTestFiles.uploadKycDocuments(documentService, partnerId);
        kycService.verify(partnerId);
        statusService.updateStatus(partnerId, PartnerStatus.ACTIVE, null);
    }

    private record Place(UUID stateId, UUID cityId, UUID cityOfAnotherStateId) {
    }

    /** A real state with one of its cities, plus a city of a different state (seeded by V17/V21). */
    private Place aPlace() {
        UUID stateId = null;
        UUID cityId = null;
        for (StateSummary state : geography.listStates()) {
            List<CitySummary> cities = geography.listCities(state.id());
            if (cities.isEmpty()) {
                continue;
            }
            if (stateId == null) {
                stateId = state.id();
                cityId = cities.getFirst().id();
            } else {
                return new Place(stateId, cityId, cities.getFirst().id());
            }
        }
        throw new IllegalStateException("The test database needs at least two states with cities (V17/V21 seed data).");
    }

    // ---- encryption at rest --------------------------------------------------------------------------

    @Test
    void aadhaarPanAndAccountNumber_areCiphertextOnDisk_decryptedOnLoad_andMaskedInViews() {
        String aadhaar = randomAadhaar();
        String pan = randomPan();
        PartnerView created = partnerService.create(aCommand(randomMobile(), randomEmail(), aadhaar, pan, null));
        bankDetailService.upsert(created.id(),
                new UpdatePartnerBankDetailCommand("IT HOLDER", "IT Bank", "123456789012", "SBIN0001234"));

        Map<String, Object> kycRow = jdbc.queryForMap("SELECT aadhaar_number, pan_number, aadhaar_number_hash "
                + "FROM partner_kyc WHERE partner_id = ?", created.id());
        assertThat((String) kycRow.get("aadhaar_number")).doesNotContain(aadhaar);
        assertThat((String) kycRow.get("pan_number")).doesNotContain(pan);
        assertThat((String) kycRow.get("aadhaar_number_hash")).hasSize(64).doesNotContain(aadhaar);
        String rawAccount = jdbc.queryForObject("SELECT account_number FROM partner_bank_detail WHERE partner_id = ?",
                String.class, created.id());
        assertThat(rawAccount).doesNotContain("123456789012");

        PartnerKyc loaded = kycs.findByPartnerId(created.id()).orElseThrow();
        assertThat(loaded.getAadhaarNumber()).isEqualTo(aadhaar);
        assertThat(loaded.getPanNumber()).isEqualTo(pan);

        // No security context here, so no partner.view_sensitive: masked.
        PartnerView fetched = partnerService.get(created.id());
        assertThat(fetched.kyc().aadhaarNumber()).isEqualTo("********" + aadhaar.substring(8));
        assertThat(fetched.kyc().panNumber()).isEqualTo("******" + pan.substring(6));
        assertThat(fetched.bankDetail().accountNumber()).isEqualTo("********9012");
    }

    // ---- registration --------------------------------------------------------------------------------

    @Test
    void registration_bindsTheDefaultRuleFromToday_andStartsTheStatusHistory() {
        PartnerView created = registerPartner();

        assertThat(created.partnerCode()).matches("PRT\\d{7}");
        assertThat(created.status()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
        assertThat(created.approvedAt()).isNull();
        assertThat(created.currentRule().commissionRuleId()).isEqualTo(defaultRule.id());
        assertThat(created.currentRule().effectiveFrom()).isEqualTo(LocalDate.now(clock));

        assertThat(assignmentService.list(created.id())).singleElement().satisfies(assignment -> {
            assertThat(assignment.state()).isEqualTo(PartnerRuleAssignmentState.CURRENT);
            assertThat(assignment.reason()).isEqualTo("Default rule at registration");
        });
        assertThat(statusService.listStatusHistory(created.id(), PageRequest.of(0, 10)).content())
                .singleElement().satisfies(row -> {
                    assertThat(row.fromStatus()).isNull();
                    assertThat(row.toStatus()).isEqualTo(PartnerStatus.PENDING_APPROVAL);
                });
    }

    @Test
    void aadhaarAndPan_belongToOnePartnerForever_inTheServiceAndInTheDatabase() {
        String aadhaar = randomAadhaar();
        String pan = randomPan();
        PartnerView first = partnerService.create(aCommand(randomMobile(), randomEmail(), aadhaar, pan, null));

        // Same PAN in lowercase hashes the same - still the same person.
        assertThatThrownBy(() -> partnerService.create(aCommand(randomMobile(), randomEmail(), randomAadhaar(),
                pan.toLowerCase(Locale.ROOT), null))).isInstanceOf(ConflictException.class).hasMessageContaining("PAN");
        assertThatThrownBy(() -> partnerService.create(aCommand(randomMobile(), randomEmail(), aadhaar, randomPan(), null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Aadhaar");

        // Termination does NOT free identity numbers.
        approve(first.id());
        statusService.updateStatus(first.id(), PartnerStatus.TERMINATED, "IT exit");
        assertThatThrownBy(() -> partnerService.create(aCommand(randomMobile(), randomEmail(), randomAadhaar(), pan, null)))
                .isInstanceOf(ConflictException.class);

        // Database backstop, service bypassed.
        PartnerView second = registerPartner();
        String firstPanHash = kycs.findByPartnerId(first.id()).orElseThrow().getPanNumberHash();
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_kyc SET pan_number_hash = ? WHERE partner_id = ?",
                firstPanHash, second.id())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void mobileAndEmail_areUniqueAmongLivePartners_andOnlyTerminationFreesThem() {
        String mobile = randomMobile();
        String email = randomEmail();
        PartnerView first = partnerService.create(aCommand(mobile, email, randomAadhaar(), randomPan(), null));

        assertThatThrownBy(() -> partnerService.create(aCommand(mobile, randomEmail(), randomAadhaar(), randomPan(), null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("mobile");
        assertThatThrownBy(() -> partnerService.create(aCommand(randomMobile(), email, randomAadhaar(), randomPan(), null)))
                .isInstanceOf(ConflictException.class).hasMessageContaining("email");

        // Database backstop: the partial unique index, service bypassed.
        PartnerView second = registerPartner();
        assertThatThrownBy(() -> jdbc.update("UPDATE partner SET mobile_number = ? WHERE id = ?", mobile, second.id()))
                .isInstanceOf(DataIntegrityViolationException.class);

        // REJECTED still holds them (it can be resubmitted)...
        statusService.updateStatus(first.id(), PartnerStatus.REJECTED, "IT reject");
        assertThatThrownBy(() -> partnerService.create(aCommand(mobile, randomEmail(), randomAadhaar(), randomPan(), null)))
                .isInstanceOf(ConflictException.class);

        // ...TERMINATED frees them.
        statusService.updateStatus(first.id(), PartnerStatus.PENDING_APPROVAL, null);
        approve(first.id());
        statusService.updateStatus(first.id(), PartnerStatus.TERMINATED, "IT exit");
        PartnerView reuse = partnerService.create(aCommand(mobile, email, randomAadhaar(), randomPan(), null));
        assertThat(reuse.mobileNumber()).isEqualTo(mobile);
        assertThat(reuse.email()).isEqualTo(email);
    }

    /**
     * Two admins register the same person at the same moment. Both pass the "already exists?" check before
     * either commits; the unique index on the PAN hash must still let exactly one of them through.
     */
    @Test
    void samePersonRegisteredTwiceAtOnce_exactlyOneSucceeds() throws Exception {
        String aadhaar = randomAadhaar();
        String pan = randomPan();
        CountDownLatch startTogether = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<PartnerView> register = () -> {
                startTogether.await();
                return partnerService.create(aCommand(randomMobile(), randomEmail(), aadhaar, pan, null));
            };
            Future<PartnerView> a = pool.submit(register);
            Future<PartnerView> b = pool.submit(register);
            startTogether.countDown();

            int succeeded = 0;
            for (Future<PartnerView> outcome : List.of(a, b)) {
                try {
                    outcome.get(30, TimeUnit.SECONDS);
                    succeeded++;
                } catch (ExecutionException e) {
                    // Both are answered with 409 by GlobalExceptionHandler.
                    assertThat(e.getCause()).isInstanceOfAny(ConflictException.class, DataIntegrityViolationException.class);
                }
            }
            assertThat(succeeded).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM partner_kyc WHERE pan_number_hash = ?", Long.class,
                hasher.hash(pan))).isEqualTo(1L);
    }

    // ---- status lifecycle ----------------------------------------------------------------------------

    @Test
    void lifecycle_approvalNeedsVerifiedKyc_andTheHistoryKeepsEveryStep() {
        PartnerView partner = registerPartner();

        assertThatThrownBy(() -> statusService.updateStatus(partner.id(), PartnerStatus.ACTIVE, null))
                .isInstanceOf(BusinessRuleException.class);

        approve(partner.id());
        Instant firstApproval = partnerService.get(partner.id()).approvedAt();
        assertThat(firstApproval).isNotNull();

        statusService.updateStatus(partner.id(), PartnerStatus.SUSPENDED, "IT complaint");
        PartnerView reinstated = statusService.updateStatus(partner.id(), PartnerStatus.ACTIVE, null);
        assertThat(reinstated.status()).isEqualTo(PartnerStatus.ACTIVE);
        assertThat(partnerService.get(partner.id()).approvedAt()).isEqualTo(firstApproval);

        List<PartnerStatusHistoryView> history =
                statusService.listStatusHistory(partner.id(), PageRequest.of(0, 10)).content();
        assertThat(history).extracting(PartnerStatusHistoryView::toStatus).containsExactly(PartnerStatus.ACTIVE,
                PartnerStatus.SUSPENDED, PartnerStatus.ACTIVE, PartnerStatus.PENDING_APPROVAL);
        assertThat(history.get(1).reason()).isEqualTo("IT complaint");
    }

    @Test
    void terminatedPartner_isReadOnly() {
        PartnerView partner = registerPartner();
        approve(partner.id());
        statusService.updateStatus(partner.id(), PartnerStatus.TERMINATED, "IT exit");

        assertThatThrownBy(() -> partnerService.update(partner.id(),
                new UpdatePartnerCommand("New", LocalDate.of(1990, 5, 15),
                        PartnerGender.MALE, null, randomMobile(), randomEmail(), null))).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> bankDetailService.upsert(partner.id(),
                new UpdatePartnerBankDetailCommand("IT", "IT Bank", "123456789012", "SBIN0001234")))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> statusService.updateStatus(partner.id(), PartnerStatus.ACTIVE, null))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void database_rejectsImpossibleStates_evenWhenTheServiceIsBypassed() {
        PartnerView partner = registerPartner();

        // ACTIVE without an approval time.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner SET status = 'ACTIVE' WHERE id = ?", partner.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        // An uppercase email.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner SET email = ? WHERE id = ?",
                "UPPER-" + unique() + "@EXAMPLE.COM", partner.id())).isInstanceOf(DataIntegrityViolationException.class);
        // A bank verification method without a verification time.
        bankDetailService.upsert(partner.id(), new UpdatePartnerBankDetailCommand("IT", "IT Bank", "123456789012", "SBIN0001234"));
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_bank_detail SET verification_method = 'PASSBOOK' "
                + "WHERE partner_id = ?", partner.id())).isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- addresses and bank ----------------------------------------------------------------------------

    @Test
    void address_cityOfAnotherState_isRejected_andAValidOneIsSaved() {
        Place place = aPlace();
        PartnerView partner = registerPartner();

        assertThatThrownBy(() -> addressService.upsert(partner.id(), PartnerAddressType.CURRENT,
                new PartnerAddressInput("IT road", null, place.stateId(), place.cityOfAnotherStateId(), "380015")))
                .isInstanceOf(ValidationException.class);

        PartnerAddressView saved = addressService.upsert(partner.id(), PartnerAddressType.CURRENT,
                new PartnerAddressInput("IT road", null, place.stateId(), place.cityId(), "380015"));
        assertThat(addressService.get(partner.id(), PartnerAddressType.CURRENT).id()).isEqualTo(saved.id());
    }

    @Test
    void bank_pennyDropThroughTheStubProvider_verifies_andAnyChangeResetsItWithANewHold() {
        PartnerView partner = registerPartner();
        bankDetailService.upsert(partner.id(),
                new UpdatePartnerBankDetailCommand("IT HOLDER", "IT Bank", "123456789012", "SBIN0001234"));

        PartnerBankDetailView verified = bankDetailService.verify(partner.id(), PartnerBankVerificationMethod.PENNY_DROP);
        assertThat(verified.verified()).isTrue();
        assertThat(verified.verificationMethod()).isEqualTo(PartnerBankVerificationMethod.PENNY_DROP);
        assertThat(verified.verificationRef()).startsWith("stub-");

        PartnerBankDetailView changed = bankDetailService.upsert(partner.id(),
                new UpdatePartnerBankDetailCommand("IT HOLDER", "IT Bank", "999988887777", "SBIN0001234"));
        assertThat(changed.verified()).isFalse();
        assertThat(changed.verificationRef()).isNull();
        assertThat(changed.payoutHoldUntil()).isAfter(Instant.now().plus(Duration.ofHours(23)));
    }

    // ---- commission rules on dates -------------------------------------------------------------------

    @Test
    void ruleTimeline_futureChange_cancel_andRescheduleOnTheSameDate() {
        PartnerView partner = registerPartner();
        PartnerCommissionRuleView gold = newRule("IT gold");
        LocalDate inTenDays = LocalDate.now(clock).plusDays(10);

        PartnerRuleAssignmentView scheduled = assignmentService.assign(partner.id(),
                new AssignPartnerRuleCommand(gold.id(), inTenDays, "IT upgrade"));
        assertThat(scheduled.state()).isEqualTo(PartnerRuleAssignmentState.UPCOMING);
        assertThat(assignmentService.list(partner.id())).extracting(PartnerRuleAssignmentView::state)
                .containsExactly(PartnerRuleAssignmentState.UPCOMING, PartnerRuleAssignmentState.CURRENT);
        assertThat(partnerService.get(partner.id()).currentRule().commissionRuleId()).isEqualTo(defaultRule.id());
        assertThatThrownBy(() -> assignmentService.assign(partner.id(),
                new AssignPartnerRuleCommand(defaultRule.id(), inTenDays, "IT clash"))).isInstanceOf(ConflictException.class);

        assertThat(assignmentService.cancel(partner.id(), scheduled.id(), "IT mistake").state())
                .isEqualTo(PartnerRuleAssignmentState.CANCELLED);
        // A cancelled change frees its date.
        PartnerRuleAssignmentView rescheduled = assignmentService.assign(partner.id(),
                new AssignPartnerRuleCommand(gold.id(), inTenDays, "IT upgrade again"));
        assertThat(rescheduled.state()).isEqualTo(PartnerRuleAssignmentState.UPCOMING);

        // Database backstops, service bypassed: "INACTIVE" without cancel time, and two live rows on one date.
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_rule_assignment SET status = 'INACTIVE' WHERE id = ?",
                rescheduled.id())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE partner_rule_assignment SET status = 'ACTIVE', cancelled_at = NULL "
                + "WHERE id = ?", scheduled.id())).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** Touches every partner in the shared database, so it uses its own far-future date and cleans up after itself. */
    @Test
    void applyToPartners_doesExactlyWhatThePreviewPromised_andIsSafeToRunAgain() {
        PartnerView first = registerPartner();
        PartnerView second = registerPartner();
        PartnerCommissionRuleView newTerms = newRule("IT new terms");
        LocalDate date = LocalDate.of(2100, 1, 1).plusDays(RANDOM.nextInt(20_000));
        try {
            PartnerRuleImpactView preview = assignmentService.previewImpact(newTerms.id(), date);
            PartnerRuleApplyResult applied = assignmentService.applyToPartners(newTerms.id(), date, "IT FY terms");

            assertThat(applied.failures()).isEmpty();
            assertThat((long) applied.processedPartners()).isEqualTo(preview.eligiblePartners());
            assertThat((long) applied.assigned()).isEqualTo(preview.willMove());
            assertThat((long) applied.alreadyOnRule()).isEqualTo(preview.alreadyOnRule());
            assertThat((long) applied.skippedSameDateConflicts()).isEqualTo(preview.sameDateConflicts());
            for (UUID partnerId : List.of(first.id(), second.id())) {
                assertThat(assignmentService.list(partnerId)).anySatisfy(a -> {
                    assertThat(a.commissionRuleId()).isEqualTo(newTerms.id());
                    assertThat(a.effectiveFrom()).isEqualTo(date);
                    assertThat(a.state()).isEqualTo(PartnerRuleAssignmentState.UPCOMING);
                });
            }

            assertThat(assignmentService.previewImpact(newTerms.id(), date).willMove()).isZero();
            PartnerRuleApplyResult again = assignmentService.applyToPartners(newTerms.id(), date, "IT FY terms");
            assertThat(again.assigned()).isZero();
            assertThat(again.alreadyOnRule()).isEqualTo(applied.assigned() + applied.alreadyOnRule());
        } finally {
            jdbc.update("DELETE FROM partner_rule_assignment WHERE effective_from = ?", date);
        }
    }

    // ---- list filters and export ---------------------------------------------------------------------

    @Test
    void listFiltersFindThePartner_andTheExportNeverContainsIdentityNumbers() throws Exception {
        Place place = aPlace();
        String aadhaar = randomAadhaar();
        String pan = randomPan();
        PartnerView partner = partnerService.create(aCommand(randomMobile(), randomEmail(), aadhaar, pan,
                new PartnerAddressInput("IT line 1", null, place.stateId(), place.cityId(), "380015")));
        // S4-PARKED PartnerTestFiles.uploadKycDocuments(documentService, partner.id());
        kycService.verify(partner.id());
        LocalDate today = LocalDate.now(clock);

        PartnerSearchCriteria everything = new PartnerSearchCriteria(Set.of(PartnerStatus.PENDING_APPROVAL),
                partner.partnerCode(), true, today, today, Set.of(place.stateId()), Set.of(place.cityId()));
        assertThat(partnerService.list(everything, PageRequest.of(0, 20)).content())
                .extracting(PartnerSummaryView::id).containsExactly(partner.id());
        PartnerSearchCriteria unverified = new PartnerSearchCriteria(null, partner.partnerCode(), false, null, null, null, null);
        assertThat(partnerService.list(unverified, PageRequest.of(0, 20)).content()).isEmpty();
        PartnerSearchCriteria byEmailAnyCase = new PartnerSearchCriteria(null, partner.email().toUpperCase(Locale.ROOT),
                null, null, null, null, null);
        assertThat(partnerService.list(byEmailAnyCase, PageRequest.of(0, 20)).content())
                .extracting(PartnerSummaryView::id).contains(partner.id());

        byte[] xlsx = partnerService.exportToExcel(Set.of(partner.id()),
                new PartnerSearchCriteria(null, null, null, null, null, null, null));
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = workbook.getSheetAt(0);
            assertThat(sheet.getLastRowNum()).isEqualTo(1);
            List<String> headers = new ArrayList<>();
            sheet.getRow(0).forEach(cell -> headers.add(cell.getStringCellValue()));
            assertThat(headers).noneMatch(h -> h.contains("Aadhaar") || h.contains("PAN") || h.contains("Account"));
            Row row = sheet.getRow(1);
            assertThat(row.getCell(0).getStringCellValue()).isEqualTo(partner.partnerCode());
            assertThat(row.getCell(headers.indexOf("KYC Verified")).getStringCellValue()).isEqualTo("Yes");
            assertThat(row.getCell(headers.indexOf("Bank Verified")).getStringCellValue()).isEqualTo("No");
            for (Cell cell : row) {
                assertThat(cell.getStringCellValue()).doesNotContain(aadhaar).doesNotContain(pan);
            }
        }
    }
}
