package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.partner.domain.Partner;
import in.anytimework.atwbackend.partner.domain.PartnerRepository;
import in.anytimework.atwbackend.partner.domain.PartnerStatus;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.util.UUID;

/**
 * Small checks every partner service repeats - kept in one place so the messages and the locking rule are
 * identical everywhere. Package-private: only this module's services use it.
 */
final class PartnerChecks {

    static final String PARTNER_NOT_FOUND = "Partner not found";

    /** Confirmed by the developer on 2026-12-24 for both ways of adding a partner (manual and Aadhaar e-KYC). */
    static final int MINIMUM_AGE_YEARS = 18;
    static final String UNDER_AGE_MESSAGE = "A partner must be at least " + MINIMUM_AGE_YEARS + " years old.";

    private PartnerChecks() {
    }

    /**
     * True when someone born on {@code dateOfBirth} has had their 18th birthday on or before {@code today}.
     * {@code today} comes from the application clock, so "today" is the Indian date. A person born on
     * 29 February counts as 18 from 1 March in a non-leap year (that is how {@link Period} counts).
     */
    static boolean isAdult(LocalDate dateOfBirth, LocalDate today) {
        return dateOfBirth != null && Period.between(dateOfBirth, today).getYears() >= MINIMUM_AGE_YEARS;
    }

    /** @throws BusinessRuleException (422) when the partner is under 18 */
    static void requireAdult(LocalDate dateOfBirth, Clock clock) {
        if (!isAdult(dateOfBirth, LocalDate.now(clock))) {
            throw new BusinessRuleException(UNDER_AGE_MESSAGE);
        }
    }

    static Partner find(PartnerRepository partners, UUID partnerId) {
        return partners.findById(partnerId).orElseThrow(() -> new ResourceNotFoundException(PARTNER_NOT_FOUND));
    }

    /**
     * Loads the partner with a row lock held until the transaction ends. Two requests that both lock the same
     * partner run one after the other, never interleaved - e.g. "approve" (needs verified KYC) and "edit KYC"
     * (clears the verification) can never both succeed on stale data.
     */
    static Partner lock(PartnerRepository partners, UUID partnerId) {
        return partners.findByIdForUpdate(partnerId).orElseThrow(() -> new ResourceNotFoundException(PARTNER_NOT_FOUND));
    }

    /** {@link #lock} plus "a TERMINATED partner is read-only" - for every write except status changes. */
    static Partner lockEditable(PartnerRepository partners, UUID partnerId) {
        Partner partner = lock(partners, partnerId);
        requireNotTerminated(partner);
        return partner;
    }

    static void requireNotTerminated(Partner partner) {
        if (partner.getStatus() == PartnerStatus.TERMINATED) {
            throw new BusinessRuleException("This partner is TERMINATED and can no longer be changed.");
        }
    }

    static void requireExists(PartnerRepository partners, UUID partnerId) {
        if (!partners.existsById(partnerId)) {
            throw new ResourceNotFoundException(PARTNER_NOT_FOUND);
        }
    }

    static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.strip() : null;
    }
}
