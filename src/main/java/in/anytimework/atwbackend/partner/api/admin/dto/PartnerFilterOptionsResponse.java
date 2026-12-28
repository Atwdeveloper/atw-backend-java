package in.anytimework.atwbackend.partner.api.admin.dto;

import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;

import java.util.List;

/** Only the states/cities used by at least one partner address. */
public record PartnerFilterOptionsResponse(List<StateSummary> states, List<CitySummary> cities) {
}
