package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;

import java.util.Set;

/** List filters for the admin commission-rule screen: multiselect status plus a case-insensitive name search. */
public record PartnerCommissionRuleSearchCriteria(Set<ActiveStatus> statuses, String search) {
}
