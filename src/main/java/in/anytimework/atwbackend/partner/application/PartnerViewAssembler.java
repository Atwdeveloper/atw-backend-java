package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerAddress;
import in.anytimework.atwbackend.partner.domain.PartnerAddressRepository;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetail;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRule;
import in.anytimework.atwbackend.partner.domain.PartnerCommissionRuleRepository;
import in.anytimework.atwbackend.partner.domain.PartnerCompanyLinkRepository;
import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRuleAssignmentRepository;
import in.anytimework.atwbackend.partner.domain.PartnerWorkerLinkRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.kernel.ActorRef;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.shared.security.PermissionChecker;
import in.anytimework.atwbackend.shared.security.PiiMasking;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Turns partner entities into the views the admin API returns. This is <strong>the only place</strong> that
 * decides masking: Aadhaar, PAN and bank account numbers are shown with only the last 4 characters visible
 * unless the caller holds {@code partner.view_sensitive} (same {@link PermissionChecker} + {@link PiiMasking}
 * mechanism as {@code CompanyService.toView}). Several services return partner data, so keeping this in one
 * component means a new endpoint cannot forget to mask.
 *
 * <p>Single-record paths only: {@link #toView} runs about eight small queries (two are the link counts, served
 * by partial indexes), which is fine for one detail page but must never be called per row of a list.</p>
 */
@Component
class PartnerViewAssembler {

    static final String VIEW_SENSITIVE_PERMISSION = "partner.view_sensitive";

    private final PartnerKycRepository kycs;
    private final PartnerBankDetailRepository bankDetails;
    private final PartnerAddressRepository addresses;
    private final PartnerRuleAssignmentRepository ruleAssignments;
    private final PartnerCommissionRuleRepository rules;
    private final PartnerCompanyLinkRepository companyLinks;
    private final PartnerWorkerLinkRepository workerLinks;
    private final PermissionChecker permissionChecker;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    PartnerViewAssembler(PartnerKycRepository kycs, PartnerBankDetailRepository bankDetails,
                         PartnerAddressRepository addresses, PartnerRuleAssignmentRepository ruleAssignments,
                         PartnerCommissionRuleRepository rules, PartnerCompanyLinkRepository companyLinks,
                         PartnerWorkerLinkRepository workerLinks, PermissionChecker permissionChecker,
                         AdminActorLookupService adminActorLookup, Clock clock) {
        this.kycs = kycs;
        this.bankDetails = bankDetails;
        this.addresses = addresses;
        this.ruleAssignments = ruleAssignments;
        this.rules = rules;
        this.companyLinks = companyLinks;
        this.workerLinks = workerLinks;
        this.permissionChecker = permissionChecker;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    PartnerView toView(Partner partner) {
        boolean unmasked = permissionChecker.has(VIEW_SENSITIVE_PERMISSION);
        PartnerKyc kyc = kycs.findByPartnerId(partner.getId()).orElse(null);
        PartnerBankDetail bankDetail = bankDetails.findByPartnerId(partner.getId()).orElse(null);
        Map<UUID, String> adminNames = adminNames(verifierOf(kyc), verifierOf(bankDetail));
        List<PartnerAddressView> addressViews = addresses.findByPartnerId(partner.getId()).stream()
                .sorted(Comparator.comparing(PartnerAddress::getAddressType))
                .map(PartnerViewAssembler::toAddressView)
                .toList();
        return new PartnerView(partner.getId(), partner.getPartnerCode(), partner.getFullName(),
                partner.getDateOfBirth(), partner.getGender(), partner.getFatherName(), partner.getMobileNumber(),
                partner.getMobileVerifiedAt() != null, partner.getMobileVerifiedAt(), partner.getEmail(),
                partner.getWorkExperienceYears(), partner.getStatus(), partner.getStatusReason(), partner.getApprovedAt(),
                kyc == null ? null : toKycView(kyc, unmasked, adminNames),
                bankDetail == null ? null : toBankView(bankDetail, unmasked, adminNames),
                addressViews, currentRule(partner.getId()),
                companyLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId()),
                workerLinks.countByPartnerIdAndEffectiveToIsNull(partner.getId()),
                partner.getCreatedAt(), partner.getUpdatedAt());
    }

    PartnerKycView toKycView(PartnerKyc kyc) {
        return toKycView(kyc, permissionChecker.has(VIEW_SENSITIVE_PERMISSION), adminNames(verifierOf(kyc)));
    }

    PartnerBankDetailView toBankView(PartnerBankDetail detail) {
        return toBankView(detail, permissionChecker.has(VIEW_SENSITIVE_PERMISSION), adminNames(verifierOf(detail)));
    }

    static PartnerAddressView toAddressView(PartnerAddress address) {
        return new PartnerAddressView(address.getId(), address.getAddressType(), address.getAddress().getLine1(),
                address.getAddress().getLine2(), address.getAddress().getStateId(), address.getAddress().getCityId(),
                address.getAddress().getPincode());
    }

    private static PartnerKycView toKycView(PartnerKyc kyc, boolean unmasked, Map<UUID, String> adminNames) {
        return new PartnerKycView(mask(kyc.getAadhaarNumber(), unmasked), mask(kyc.getPanNumber(), unmasked),
                kyc.isVerified(), kyc.getVerifiedAt(),
                verifiedBy(kyc.getVerifiedAt(), kyc.getVerifiedByAdminId(), adminNames),
                kyc.isAadhaarVerifiedByEkyc(), kyc.getAadhaarEkycVerifiedAt(), kyc.getAadhaarEkycReference());
    }

    private static PartnerBankDetailView toBankView(PartnerBankDetail detail, boolean unmasked,
                                                    Map<UUID, String> adminNames) {
        return new PartnerBankDetailView(detail.getAccountHolderName(), detail.getBankName(),
                mask(detail.getAccountNumber(), unmasked), detail.getIfscCode(), detail.isVerified(),
                detail.getVerificationMethod(), detail.getVerificationRef(), detail.getVerifiedAt(),
                verifiedBy(detail.getVerifiedAt(), detail.getVerifiedByAdminId(), adminNames),
                detail.getPayoutHoldUntil());
    }

    private PartnerCurrentRuleView currentRule(UUID partnerId) {
        return ruleAssignments.findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        partnerId, ActiveStatus.ACTIVE, LocalDate.now(clock))
                .map(assignment -> new PartnerCurrentRuleView(assignment.getId(), assignment.getCommissionRuleId(),
                        rules.findById(assignment.getCommissionRuleId()).map(PartnerCommissionRule::getName).orElse(null),
                        assignment.getEffectiveFrom()))
                .orElse(null);
    }

    /** Nobody verified it yet -> null (not "System"), so the UI can simply hide the field. */
    private static ActorRef verifiedBy(Instant verifiedAt, UUID adminId, Map<UUID, String> adminNames) {
        return verifiedAt == null ? null : ActorRefs.fromAdminId(adminId, adminNames);
    }

    private static UUID verifierOf(PartnerKyc kyc) {
        return kyc != null && kyc.isVerified() ? kyc.getVerifiedByAdminId() : null;
    }

    private static UUID verifierOf(PartnerBankDetail detail) {
        return detail != null && detail.isVerified() ? detail.getVerifiedByAdminId() : null;
    }

    /** One lookup for all admin ids on the page (skipped entirely when there are none). */
    private Map<UUID, String> adminNames(UUID... adminIds) {
        Set<UUID> ids = new HashSet<>();
        for (UUID adminId : adminIds) {
            if (adminId != null) {
                ids.add(adminId);
            }
        }
        return ids.isEmpty() ? Map.of() : adminActorLookup.findNames(ids);
    }

    private static String mask(String value, boolean unmasked) {
        return unmasked ? value : PiiMasking.maskTail(value);
    }
}
