package in.anytimework.atwbackend.partner.application;

import in.anytimework.atwbackend.masterdata.application.lookup.CitySummary;
import in.anytimework.atwbackend.masterdata.application.lookup.StateSummary;

import java.util.List;

/** Filter dropdown options: only the states/cities actually used by at least one partner address. */
public record PartnerFilterOptionsView(List<StateSummary> states, List<CitySummary> cities) {
}
