package in.anytimework.atwbackend.partner.domain;

/** How a partner came to hold a company or worker. */
public enum PartnerLinkOrigin {
    /** The partner brought this company or worker to ATW. Happens once in the company's / worker's life. */
    ONBOARDING,
    /** Handed over from another partner's link (which then ended with {@link PartnerLinkEndType#TRANSFERRED}). */
    TRANSFER
}
