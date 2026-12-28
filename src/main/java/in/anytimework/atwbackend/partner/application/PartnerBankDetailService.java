package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetail;
import in.anytimework.atwbackend.partner.domain.PartnerBankDetailRepository;
import in.anytimework.atwbackend.partner.domain.PartnerBankVerificationMethod;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentRepository;
// S4-PARKED import in.anytimework.atwbackend.partner.domain.PartnerDocumentType;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.worker.application.BankVerificationPort;
import in.anytimework.atwbackend.worker.application.BankVerificationResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * A partner's payout bank account: set/replace it, and verify it by one of two methods the admin chooses
 * (spec 12.1):
 * <ul>
 *   <li><strong>PENNY_DROP</strong> - a real check through the configured {@link BankVerificationPort} (the same
 *       provider worker bank verification uses; the local profile uses a stub that always confirms). The bank
 *       must confirm the account exists, and if it reports the holder's name, that name must match.</li>
 *   <li><strong>PASSBOOK</strong> - the admin confirms by looking at the passbook / cancelled cheque. From slice 4
 *       the passbook image must be uploaded first.</li>
 * </ul>
 *
 * <p>Any real change to the details clears the verification and starts a new 24-hour payout hold (spec 12.1),
 * so a hijacked account change cannot be paid out at once.</p>
 *
 * <p><strong>Why PENNY_DROP runs in three steps:</strong> the provider is an outside HTTP call that can take
 * seconds. Holding a database transaction (and the partner row lock) open during it would block other admins
 * and use up database connections. So: (1) a short transaction reads what to verify, (2) the provider is called
 * with no transaction open, (3) a short transaction re-locks and saves the result - but only if the details
 * did not change in between (checked by the row's version number); otherwise 409, verify again.</p>
 */
@Service
public class PartnerBankDetailService {

    static final Duration PAYOUT_HOLD = Duration.ofHours(24);

    private final PartnerRepository partners;
    private final PartnerBankDetailRepository bankDetails;
    // S4-PARKED private final PartnerDocumentRepository partnerDocuments;
    private final BankVerificationPort bankVerificationPort;
    private final PartnerViewAssembler views;
    private final CurrentAdmin currentAdmin;
    private final Clock clock;
    private final TransactionTemplate requiresNewTransaction;

    PartnerBankDetailService(PartnerRepository partners, PartnerBankDetailRepository bankDetails,
                             // S4-PARKED PartnerDocumentRepository partnerDocuments,
                             BankVerificationPort bankVerificationPort, PartnerViewAssembler views,
                             CurrentAdmin currentAdmin, Clock clock, PlatformTransactionManager transactionManager) {
        this.partners = partners;
        this.bankDetails = bankDetails;
        // S4-PARKED this.partnerDocuments = partnerDocuments;
        this.bankVerificationPort = bankVerificationPort;
        this.views = views;
        this.currentAdmin = currentAdmin;
        this.clock = clock;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * Creates or replaces the bank account. Sending exactly what is on file changes nothing; any real change
     * clears the verification and sets {@code payoutHoldUntil} to now + 24h. A TERMINATED partner is read-only.
     */
    @Transactional
    public PartnerBankDetailView upsert(UUID partnerId, UpdatePartnerBankDetailCommand command) {
        PartnerChecks.lockEditable(partners, partnerId);
        Instant holdUntil = clock.instant().plus(PAYOUT_HOLD);
        String holderName = command.accountHolderName().strip();
        String bankName = command.bankName().strip();
        PartnerBankDetail detail = bankDetails.findByPartnerId(partnerId).orElse(null);
        if (detail == null) {
            detail = bankDetails.saveAndFlush(new PartnerBankDetail(partnerId, holderName, bankName,
                    command.accountNumber(), command.ifscCode(), holdUntil));
        } else if (detail.replaceDetails(holderName, bankName, command.accountNumber(), command.ifscCode(), holdUntil)) {
            detail = bankDetails.saveAndFlush(detail);
        }
        return views.toBankView(detail);
    }

    /**
     * Verifies the account on file with the chosen method. Verifying an already-verified account changes nothing
     * (and does not call the provider again). Deliberately NOT {@code @Transactional} - see the class comment.
     *
     * @throws BusinessRuleException (422) no bank details yet, partner TERMINATED, or the bank could not
     *                               confirm the account
     * @throws ConflictException     (409) the bank's name does not match, or the details changed meanwhile
     */
    public PartnerBankDetailView verify(UUID partnerId, PartnerBankVerificationMethod method) {
        if (method == PartnerBankVerificationMethod.PASSBOOK) {
            return requiresNewTransaction.execute(status -> saveVerification(partnerId, method, null, null));
        }
        // Step 1 - short read-only look at what is on file.
        BankSnapshot snapshot = requiresNewTransaction.execute(status -> {
            Partner partner = PartnerChecks.find(partners, partnerId);
            PartnerChecks.requireNotTerminated(partner);
            PartnerBankDetail detail = requireDetail(partnerId);
            boolean verified = detail.isVerified();
            return new BankSnapshot(detail.getAccountNumber(), detail.getIfscCode(), detail.getAccountHolderName(),
                    detail.getVersion(), verified, verified ? views.toBankView(detail) : null);
        });
        if (snapshot.alreadyVerified()) {
            return snapshot.currentView();
        }
        // Step 2 - the outside call, with no transaction open.
        BankVerificationResult result = bankVerificationPort.verify(snapshot.accountNumber(), snapshot.ifscCode());
        if (!result.exists()) {
            throw new BusinessRuleException(
                    "The bank could not confirm this account - please re-check the account number and IFSC code.");
        }
        if (result.nameAtBank() != null && !namesMatch(snapshot.accountHolderName(), result.nameAtBank())) {
            throw new ConflictException("The bank's name on this account does not match the declared account "
                    + "holder name - please correct it and try again.");
        }
        // Step 3 - short transaction that saves the result if nothing changed meanwhile.
        return requiresNewTransaction.execute(status ->
                saveVerification(partnerId, method, result.providerReference(), snapshot.version()));
    }

    private PartnerBankDetailView saveVerification(UUID partnerId, PartnerBankVerificationMethod method,
                                                   String verificationRef, Long expectedVersion) {
        PartnerChecks.lockEditable(partners, partnerId);
        PartnerBankDetail detail = requireDetail(partnerId);
        if (detail.isVerified()) {
            return views.toBankView(detail);
        }
        // S4-PARKED-NOTE: partner documents (slice 4) are parked - see docs/partner-module-guide.md section 7.
        // S4-PARKED // Checked under the partner row lock that removing / replacing a document also takes.
        // S4-PARKED if (method == PartnerBankVerificationMethod.PASSBOOK
        // S4-PARKED         && !partnerDocuments.existsByPartnerIdAndDocumentType(partnerId, PartnerDocumentType.BANK_PASSBOOK)) {
        // S4-PARKED     throw new BusinessRuleException("Upload the passbook first page or a cancelled cheque (BANK_PASSBOOK) "
        // S4-PARKED             + "before verifying by passbook.");
        // S4-PARKED }
        if (expectedVersion != null && detail.getVersion() != expectedVersion) {
            throw new ConflictException("The bank details changed while they were being verified - please verify again.");
        }
        detail.markVerified(method, verificationRef, currentAdmin.id().orElse(null), clock.instant());
        return views.toBankView(bankDetails.saveAndFlush(detail));
    }

    private PartnerBankDetail requireDetail(UUID partnerId) {
        return bankDetails.findByPartnerId(partnerId)
                .orElseThrow(() -> new BusinessRuleException("No bank details on file for this partner yet."));
    }

    /** Same match policy as {@code WorkerBankDetailService}: case- and extra-whitespace-insensitive. */
    private static boolean namesMatch(String declared, String atBank) {
        return normalize(declared).equals(normalize(atBank));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    /** What step 1 read. {@code currentView} is filled only when {@code alreadyVerified} (nothing left to do). */
    private record BankSnapshot(String accountNumber, String ifscCode, String accountHolderName, long version,
                                boolean alreadyVerified, PartnerBankDetailView currentView) {
    }
}
