package in.anytimework.atwbackend.partner.domain;

import java.util.UUID;

/**
 * One row of {@link PartnerRuleAssignmentRepository#countPartnersByRuleOn}: how many partners are on a given
 * rule on a given date. A Spring Data interface projection - the query's column aliases ({@code "ruleId"},
 * {@code "partnerCount"}) map onto these getters.
 */
public interface PartnerRuleCount {

    UUID getRuleId();

    Long getPartnerCount();
}
