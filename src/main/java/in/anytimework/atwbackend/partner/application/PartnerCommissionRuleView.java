package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Read model returned by every {@link PartnerCommissionRuleService} method, converted into the wire-level
 * {@code PartnerCommissionRuleResponse} by the controller.
 */
public record PartnerCommissionRuleView(UUID id, String name, String description, BigDecimal companySharePercent,
                                        BigDecimal workerSharePercent, BigDecimal monthlyCapPerCompany,
                                        boolean defaultRule, ActiveStatus status, Instant createdAt,
                                        Instant updatedAt) {
}
