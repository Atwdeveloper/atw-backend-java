package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;

/**
 * A partner's payout bank account. {@code accountNumber} is masked (last 4 visible) unless the caller holds
 * {@code partner.view_sensitive}. {@code payoutHoldUntil}: no payout before this moment (24h after the last
 * change - enforced by Phase 2 payouts).
 */
public record PartnerBankDetailView(
        String accountHolderName,
        String bankName,
        String accountNumber,
        String ifscCode,
        boolean verified,
        PartnerBankVerificationMethod verificationMethod,
        String verificationRef,
        Instant verifiedAt,
        ActorRef verifiedBy,
        Instant payoutHoldUntil
) {
}
