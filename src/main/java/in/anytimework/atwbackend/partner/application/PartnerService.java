package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerAddressType;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerLinkCount;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignment;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistory;
import in.anytimework.atwbackend.partner.domain.PartnerStatusHistoryRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.export.ExcelWriter;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Partner registration, profile edits, the admin list and the Excel export. Status changes, KYC, bank
 * details, addresses, commission-rule assignments and the Aadhaar e-KYC wizard each have their own service in
 * this package.
 *
 * <p><strong>Registration</strong> has two entry points - {@link #create} (manual: the admin types everything)
 * and {@code PartnerIntakeService.register} (Aadhaar e-KYC) - which both end in {@link #register}. It writes
 * everything in ONE transaction, so a partner can never exist half-created: the partner row, KYC, the optional
 * addresses, the default commission rule from today, and the first status-history row. Uniqueness is checked
 * up front for a clear 409 message; the database's unique indexes are the real guarantee if two admins register
 * the same person at the same moment (the slower one then also gets 409, via {@code GlobalExceptionHandler}).</p>
 *
 * <p>Authorization is enforced at the controller ({@code partner.view/create/edit/export}); masking of the
 * KYC/bank numbers happens in {@link PartnerViewAssembler}.</p>
 */
@Service
public class PartnerService {

    static final String REGISTRATION_RULE_REASON = "Default rule at registration";
    static final String MANUAL_REGISTRATION_REASON = "Registered manually";

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT =
            Set.of("fullName", "partnerCode", "status", "workExperienceYears", "createdAt");

    /**
     * Column order for {@link #exportToExcel}. Deliberately WITHOUT Aadhaar, PAN or bank account numbers: an
     * Excel file gets emailed and copied around, so identity numbers stay in the system (data minimization).
     */
    private static final List<String> EXPORT_HEADERS = List.of("Partner Code", "Full Name", "Mobile Number",
            "Email", "Work Experience (Years)", "Status", "KYC Verified", "Bank Verified", "Created At");

    /** Keeps every {@code IN (...)} list far below PostgreSQL's limit of 32,767 bind parameters, even on huge exports. */
    private static final int LOOKUP_CHUNK_SIZE = 1000;

    private final PartnerRepository partners;
    private final PartnerAddressRepository addresses;
    private final PartnerKycRepository kycs;
    private final PartnerBankDetailRepository bankDetails;
    private final PartnerStatusHistoryRepository statusHistory;
    private final PartnerRuleAssignmentRepository ruleAssignments;
    private final PartnerCommissionRuleRepository rules;
    private final PartnerCompanyLinkRepository companyLinks;
    private final PartnerWorkerLinkRepository workerLinks;
    private final PartnerAddressService addressService;
    private final PartnerIdentityNumberHasher identityHasher;
    private final PartnerViewAssembler views;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    PartnerService(PartnerRepository partners, PartnerAddressRepository addresses, PartnerKycRepository kycs,
                   PartnerBankDetailRepository bankDetails, PartnerStatusHistoryRepository statusHistory,
                   PartnerRuleAssignmentRepository ruleAssignments, PartnerCommissionRuleRepository rules,
                   PartnerCompanyLinkRepository companyLinks, PartnerWorkerLinkRepository workerLinks,
                   PartnerAddressService addressService, PartnerIdentityNumberHasher identityHasher,
                   PartnerViewAssembler views, CurrentAdmin currentAdmin, Clock clock) {
        this.partners = partners;
        this.addresses = addresses;
        this.kycs = kycs;
        this.bankDetails = bankDetails;
        this.statusHistory = statusHistory;
        this.ruleAssignments = ruleAssignments;
        this.rules = rules;
        this.companyLinks = companyLinks;
        this.workerLinks = workerLinks;
        this.addressService = addressService;
        this.identityHasher = identityHasher;
        this.views = views;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<PartnerSummaryView> list(PartnerSearchCriteria criteria, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        Page<Partner> page = partners.findAll(Specifications.allOf(buildPredicates(criteria)), pageable);
        // One extra query for the whole page (never one per row) to fill the "KYC verified" column.
        List<UUID> pageIds = page.getContent().stream().map(Partner::getId).toList();
        Set<UUID> kycVerified = inChunks(pageIds, kycs::findVerifiedPartnerIds);
        // Two grouped queries for the whole page (a page holds at most 500 rows) fill the link-count columns.
        Map<UUID, Long> companyCounts = pageIds.isEmpty() ? Map.of() : linkCounts(companyLinks.countCurrentByPartnerIds(pageIds));
        Map<UUID, Long> workerCounts = pageIds.isEmpty() ? Map.of() : linkCounts(workerLinks.countCurrentByPartnerIds(pageIds));
        return PageResponse.from(page.map(partner -> toSummaryView(partner, kycVerified.contains(partner.getId()),
                companyCounts.getOrDefault(partner.getId(), 0L), workerCounts.getOrDefault(partner.getId(), 0L))));
    }

    @Transactional(readOnly = true)
    public PartnerView get(UUID id) {
        return views.toView(PartnerChecks.find(partners, id));
    }

    /**
     * Registers a partner manually (every value typed by the admin) - see {@link #register} for what happens.
     */
    @Transactional
    public PartnerView create(CreatePartnerCommand command) {
        return register(new PartnerRegistration(command.fullName(), command.dateOfBirth(), command.gender(),
                command.fatherName(), command.mobileNumber(), null, command.email(), command.workExperienceYears(),
                command.aadhaarNumber(), command.panNumber(), null, command.permanentAddress(),
                command.currentAddress(), MANUAL_REGISTRATION_REASON));
    }

    /**
     * Creates a partner in status PENDING_APPROVAL, bound to today's default commission rule - the shared end of
     * both ways of adding a partner. Every refusal happens before anything is written.
     *
     * <p>Package-private on purpose: only {@link #create} and {@code PartnerIntakeService.register} (same
     * package) call it, and the e-KYC caller runs it inside its own transaction, together with marking the
     * verification codes as used - both commit, or neither does.</p>
     *
     * @throws ValidationException   (400) a city does not belong to its state
     * @throws BusinessRuleException (422) under 18, or no default commission rule exists yet
     * @throws ConflictException     (409) mobile/email already used by a live partner, or Aadhaar/PAN already
     *                               used by any partner ever
     */
    @Transactional
    PartnerView register(PartnerRegistration registration) {
        validateAddressIfPresent(registration.permanentAddress());
        validateAddressIfPresent(registration.currentAddress());
        PartnerChecks.requireAdult(registration.dateOfBirth(), clock);
        requireMobileAndEmailFree(registration.mobileNumber(), registration.email(), null);
        String aadhaarHash = identityHasher.hash(registration.aadhaarNumber());
        String panHash = identityHasher.hash(registration.panNumber());
        if (kycs.existsByAadhaarNumberHash(aadhaarHash)) {
            throw new ConflictException("A partner with this Aadhaar number already exists.");
        }
        if (kycs.existsByPanNumberHash(panHash)) {
            throw new ConflictException("A partner with this PAN number already exists.");
        }
        PartnerCommissionRule defaultRule = rules.findByDefaultRuleTrue().orElseThrow(() -> new BusinessRuleException(
                "No default commission rule is set. A Super Admin must create a rule and make it the default "
                        + "before partners can be registered."));

        UUID adminId = currentAdmin.id().orElse(null);
        Partner newPartner = new Partner(generatePartnerCode(), registration.fullName().strip(),
                registration.dateOfBirth(), registration.gender(), PartnerChecks.blankToNull(registration.fatherName()),
                registration.mobileNumber(), registration.email(), registration.workExperienceYears());
        if (registration.mobileVerifiedAt() != null) {
            newPartner.markMobileVerified(registration.mobileVerifiedAt());
        }
        Partner partner = partners.saveAndFlush(newPartner);
        PartnerKyc kyc = new PartnerKyc(partner.getId(), registration.aadhaarNumber(), aadhaarHash,
                registration.panNumber(), panHash);
        if (registration.aadhaarEkyc() != null) {
            kyc.markAadhaarVerifiedByEkyc(registration.aadhaarEkyc().verifiedAt(),
                    registration.aadhaarEkyc().providerReference());
        }
        kycs.saveAndFlush(kyc);
        saveAddressIfPresent(partner.getId(), PartnerAddressType.PERMANENT, registration.permanentAddress());
        saveAddressIfPresent(partner.getId(), PartnerAddressType.CURRENT, registration.currentAddress());
        ruleAssignments.save(new PartnerRuleAssignment(partner.getId(), defaultRule.getId(), LocalDate.now(clock),
                REGISTRATION_RULE_REASON, adminId));
        statusHistory.save(new PartnerStatusHistory(partner.getId(), null, PartnerStatus.PENDING_APPROVAL,
                registration.historyReason(), adminId, currentAdmin.email().orElse(null)));
        return views.toView(partner);
    }

    /**
     * Full replace of the profile fields. A TERMINATED partner is read-only (422).
     *
     * <ul>
     *   <li>A different mobile number loses its "verified by SMS OTP" mark (see {@code Partner.updateProfile}).</li>
     *   <li>A different name or date of birth removes the KYC's "Aadhaar verified by e-KYC" mark, because e-KYC
     *       confirmed the old values. The admin's own KYC verification stays - it is about the numbers.</li>
     * </ul>
     */
    @Transactional
    public PartnerView update(UUID id, UpdatePartnerCommand command) {
        Partner partner = PartnerChecks.lockEditable(partners, id);
        PartnerChecks.requireAdult(command.dateOfBirth(), clock);
        requireMobileAndEmailFree(command.mobileNumber(), command.email(), id);
        String fullName = command.fullName().strip();
        boolean identityChanged = !fullName.equals(partner.getFullName())
                || !command.dateOfBirth().equals(partner.getDateOfBirth());
        partner.updateProfile(fullName, command.dateOfBirth(), command.gender(),
                PartnerChecks.blankToNull(command.fatherName()), command.mobileNumber(), command.email(),
                command.workExperienceYears());
        partners.saveAndFlush(partner);
        if (identityChanged) {
            PartnerKyc kyc = kycs.findByPartnerId(id).orElse(null);
            if (kyc != null && kyc.clearAadhaarEkyc()) {
                kycs.saveAndFlush(kyc);
            }
        }
        return views.toView(partner);
    }

    /**
     * Excel export of the partner list: exactly {@code ids} when given (unknown ids are skipped), otherwise every
     * partner matching {@code criteria} - the same filters as {@link #list}. Newest first.
     */
    @Transactional(readOnly = true)
    public byte[] exportToExcel(Set<UUID> ids, PartnerSearchCriteria criteria) {
        List<Partner> partnerList;
        if (ids != null && !ids.isEmpty()) {
            partnerList = new ArrayList<>(partners.findAllById(ids));
            partnerList.sort(Comparator.comparing(Partner::getCreatedAt).reversed());
        } else {
            partnerList = findAllMatching(buildPredicates(criteria), Sort.by(Sort.Direction.DESC, "createdAt"));
        }
        List<UUID> partnerIds = partnerList.stream().map(Partner::getId).toList();
        Set<UUID> kycVerified = inChunks(partnerIds, kycs::findVerifiedPartnerIds);
        Set<UUID> bankVerified = inChunks(partnerIds, bankDetails::findVerifiedPartnerIds);

        List<List<Object>> rows = new ArrayList<>();
        for (Partner partner : partnerList) {
            // Arrays.asList (not List.of): work experience may be null, and List.of rejects null elements.
            rows.add(Arrays.asList(
                    partner.getPartnerCode(),
                    partner.getFullName(),
                    partner.getMobileNumber(),
                    partner.getEmail(),
                    partner.getWorkExperienceYears(),
                    partner.getStatus().name(),
                    kycVerified.contains(partner.getId()) ? "Yes" : "No",
                    bankVerified.contains(partner.getId()) ? "Yes" : "No",
                    partner.getCreatedAt() != null ? partner.getCreatedAt().toString() : null));
        }
        return ExcelWriter.write("Partners", EXPORT_HEADERS, rows);
    }

    private List<Specification<Partner>> buildPredicates(PartnerSearchCriteria criteria) {
        List<Specification<Partner>> predicates = new ArrayList<>();
        if (criteria.status() != null && !criteria.status().isEmpty()) {
            predicates.add(PartnerSpecifications.hasStatus(criteria.status()));
        }
        if (StringUtils.hasText(criteria.search())) {
            predicates.add(PartnerSpecifications.matchesSearch(criteria.search()));
        }
        if (criteria.kycVerified() != null) {
            predicates.add(PartnerSpecifications.isKycVerified(criteria.kycVerified()));
        }
        if (criteria.createdFrom() != null || criteria.createdTo() != null) {
            predicates.add(PartnerSpecifications.createdBetween(criteria.createdFrom(), criteria.createdTo(),
                    clock.getZone()));
        }
        if (criteria.stateId() != null && !criteria.stateId().isEmpty()) {
            predicates.add(PartnerSpecifications.hasState(criteria.stateId()));
        }
        if (criteria.cityId() != null && !criteria.cityId().isEmpty()) {
            predicates.add(PartnerSpecifications.hasCity(criteria.cityId()));
        }
        return predicates;
    }

    /**
     * {@code Specifications.allOf} returns null when there is no filter; the unpaged {@code findAll(spec, sort)}
     * does not accept null, so the filter-less overload is used then (same workaround as
     * {@code CompanyService.findAllMatching}).
     */
    private List<Partner> findAllMatching(List<Specification<Partner>> predicates, Sort sort) {
        Specification<Partner> spec = Specifications.allOf(predicates);
        return spec == null ? partners.findAll(sort) : partners.findAll(spec, sort);
    }

    /**
     * "Mobile/email already taken" means: by a partner who is not TERMINATED (TERMINATED frees them). Email is
     * optional, and a missing email is never "taken": without the null check, Spring Data would turn
     * {@code existsByEmail(null, ...)} into {@code email IS NULL} - "does any partner have no email?".
     */
    private void requireMobileAndEmailFree(String mobileNumber, String email, UUID ownId) {
        boolean mobileTaken = ownId == null
                ? partners.existsByMobileNumberAndStatusNot(mobileNumber, PartnerStatus.TERMINATED)
                : partners.existsByMobileNumberAndStatusNotAndIdNot(mobileNumber, PartnerStatus.TERMINATED, ownId);
        if (mobileTaken) {
            throw new ConflictException("A partner with this mobile number already exists.");
        }
        if (email == null) {
            return;
        }
        boolean emailTaken = ownId == null
                ? partners.existsByEmailAndStatusNot(email, PartnerStatus.TERMINATED)
                : partners.existsByEmailAndStatusNotAndIdNot(email, PartnerStatus.TERMINATED, ownId);
        if (emailTaken) {
            throw new ConflictException("A partner with this email already exists.");
        }
    }

    private void validateAddressIfPresent(PartnerAddressInput input) {
        if (input != null) {
            addressService.validate(input);
        }
    }

    private void saveAddressIfPresent(UUID partnerId, PartnerAddressType type, PartnerAddressInput input) {
        if (input != null) {
            addresses.save(new PartnerAddress(partnerId, type, input.line1().strip(),
                    PartnerChecks.blankToNull(input.line2()), input.stateId(), input.cityId(), input.pincode()));
        }
    }

    /** Server-generated from a dedicated sequence (like company's CMP codes): never reused, never a join key. */
    private String generatePartnerCode() {
        return "PRT" + String.format("%07d", partners.nextPartnerCodeSequenceValue());
    }

    /** Runs an {@code IN (...)} lookup in chunks of {@link #LOOKUP_CHUNK_SIZE} ids and merges the results. */
    private static Set<UUID> inChunks(List<UUID> ids, Function<List<UUID>, List<UUID>> lookup) {
        Set<UUID> result = new HashSet<>();
        for (int from = 0; from < ids.size(); from += LOOKUP_CHUNK_SIZE) {
            result.addAll(lookup.apply(ids.subList(from, Math.min(ids.size(), from + LOOKUP_CHUNK_SIZE))));
        }
        return result;
    }

    private static PartnerSummaryView toSummaryView(Partner partner, boolean kycVerified, long companyLinkCount,
                                                    long workerLinkCount) {
        return new PartnerSummaryView(partner.getId(), partner.getPartnerCode(), partner.getFullName(),
                partner.getMobileNumber(), partner.getEmail(), partner.getWorkExperienceYears(), partner.getStatus(),
                kycVerified, companyLinkCount, workerLinkCount, partner.getCreatedAt());
    }

    private static Map<UUID, Long> linkCounts(List<PartnerLinkCount> rows) {
        return rows.stream().collect(Collectors.toMap(PartnerLinkCount::getPartnerId, PartnerLinkCount::getLinkCount));
    }
}
