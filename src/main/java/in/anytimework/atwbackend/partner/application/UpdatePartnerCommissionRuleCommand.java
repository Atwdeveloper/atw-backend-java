package in.anytimework.atwbackend.partner.application;

/**
 * Input to {@link PartnerCommissionRuleService#update}: the labels only. There is intentionally no field
 * for the percentages or the cap - a rule's commercial terms can never change (see
 * {@code PartnerCommissionRule}'s Javadoc).
 */
public record UpdatePartnerCommissionRuleCommand(String name, String description) {
}
