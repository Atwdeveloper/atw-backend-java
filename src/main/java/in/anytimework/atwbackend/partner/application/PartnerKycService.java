package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerKyc;
import in.anytimework.atwbackend.partner.domain.PartnerKycRepository;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.security.PartnerIdentityNumberHasher;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/**
 * Correcting and verifying a partner's Aadhaar/PAN. "Verify" is an admin's confirmation that the numbers on
 * file match the partner's documents; from slice 4 it will also require the PAN card and both Aadhaar sides to
 * be uploaded first.
 *
 * <p>Both operations lock the partner row first, so they run strictly one after the other with an approval
 * of the same partner ({@code PartnerStatusService}): an approval can never slip through on a verification
 * that a parallel edit is just clearing.</p>
 *
 * <p>Changing a number clears the verification (the old check proved nothing about the new number). An
 * ACTIVE partner stays ACTIVE in that case - only their KYC shows as unverified until an admin re-verifies.
 * A new Aadhaar number also loses the "verified by e-KYC" mark from an Aadhaar e-KYC registration.</p>
 *
 * <p>"Verify KYC" is needed for e-KYC partners too: e-KYC confirmed the Aadhaar number, but the PAN still
 * needs the admin's check (developer's decision, 2026-12-24).</p>
 */
@Service
public class PartnerKycService {

    private final PartnerRepository partners;
    private final PartnerKycRepository kycs;
    private final PartnerIdentityNumberHasher identityHasher;
    private final PartnerViewAssembler views;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;

    PartnerKycService(PartnerRepository partners, PartnerKycRepository kycs,
                      PartnerIdentityNumberHasher identityHasher, PartnerViewAssembler views,
                      CurrentAdmin currentAdmin, Clock clock) {
        this.partners = partners;
        this.kycs = kycs;
        this.identityHasher = identityHasher;
        this.views = views;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
    }

    /**
     * Replaces both numbers. Sending the numbers already on file changes nothing (the verification stays). A
     * new Aadhaar number also removes the e-KYC mark (see {@code PartnerKyc.replaceNumbers}).
     *
     * @throws ConflictException (409) another partner already has this Aadhaar or PAN
     */
    @Transactional
    public PartnerKycView update(UUID partnerId, UpdatePartnerKycCommand command) {
        PartnerChecks.lockEditable(partners, partnerId);
        PartnerKyc kyc = findKyc(partnerId);
        String aadhaarHash = identityHasher.hash(command.aadhaarNumber());
        String panHash = identityHasher.hash(command.panNumber());
        if (kycs.existsByAadhaarNumberHashAndPartnerIdNot(aadhaarHash, partnerId)) {
            throw new ConflictException("A partner with this Aadhaar number already exists.");
        }
        if (kycs.existsByPanNumberHashAndPartnerIdNot(panHash, partnerId)) {
            throw new ConflictException("A partner with this PAN number already exists.");
        }
        if (kyc.replaceNumbers(command.aadhaarNumber(), aadhaarHash, command.panNumber(), panHash)) {
            kyc = kycs.saveAndFlush(kyc);
        }
        return views.toKycView(kyc);
    }

    /** Marks the KYC verified by the calling admin. Verifying an already-verified KYC changes nothing. */
    @Transactional
    public PartnerKycView verify(UUID partnerId) {
        PartnerChecks.lockEditable(partners, partnerId);
        PartnerKyc kyc = findKyc(partnerId);
        if (!kyc.isVerified()) {
            kyc.markVerified(currentAdmin.id().orElse(null), clock.instant());
            kyc = kycs.saveAndFlush(kyc);
        }
        return views.toKycView(kyc);
    }

    private PartnerKyc findKyc(UUID partnerId) {
        return kycs.findByPartnerId(partnerId)
                .orElseThrow(() -> new ResourceNotFoundException("Partner KYC not found"));
    }
}
