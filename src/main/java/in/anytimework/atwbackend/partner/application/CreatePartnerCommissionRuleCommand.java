package in.anytimework.atwbackend.partner.application;

import java.math.BigDecimal;

/**
 * Input to {@link PartnerCommissionRuleService#create} - built by {@code AdminPartnerCommissionRuleController}
 * from the wire-level {@code CreatePartnerCommissionRuleRequest}, so the service never depends on HTTP DTOs.
 * {@code monthlyCapPerCompany} may be {@code null} (no cap).
 */
public record CreatePartnerCommissionRuleCommand(String name, String description, BigDecimal companySharePercent,
                                                 BigDecimal workerSharePercent, BigDecimal monthlyCapPerCompany) {
}
