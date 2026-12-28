package in.anytimework.atwbackend.partner.domain;

import java.util.UUID;

/** One row of {@link PartnerLinkRepository#countCurrentByPartnerIds}: a partner and their number of current links. */
public interface PartnerLinkCount {

    UUID getPartnerId();

    long getLinkCount();
}
