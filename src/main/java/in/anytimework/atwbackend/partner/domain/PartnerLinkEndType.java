package in.anytimework.atwbackend.partner.domain;

/** How a link stopped being current. */
public enum PartnerLinkEndType {
    /** Moved to another partner: a TRANSFER link starting the same day points back to this one. */
    TRANSFERRED,
    /** Ended without a successor: from that day nobody holds the company or worker and ATW keeps the share. */
    ENDED
}
