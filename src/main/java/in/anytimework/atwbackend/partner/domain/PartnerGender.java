package in.anytimework.atwbackend.partner.domain;

/**
 * A partner's gender. The same three values as the worker module's {@code Gender}, duplicated on purpose:
 * {@code worker.domain} is not a public API of the worker module, and a three-value enum is cheaper to
 * repeat than to share across module boundaries (the same choice {@code worker.domain.Gender} documents).
 */
public enum PartnerGender {
    MALE,
    FEMALE,
    OTHER
}
