package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.api.BulkActionFailure;

import java.util.List;
import java.util.UUID;

/**
 * Result of "transfer all links" or "end all links" of one partner.
 *
 * @param companyLinks how many current company links the partner had when the run started
 * @param workerLinks  how many current worker links the partner had when the run started
 * @param succeeded    links transferred (or ended)
 * @param failures     the links that were not, each with the reason (prefixed "Company link:" / "Worker link:")
 */
public record PartnerLinkBulkResult(
        UUID partnerId,
        UUID toPartnerId,
        int companyLinks,
        int workerLinks,
        int succeeded,
        List<BulkActionFailure> failures
) {
}
