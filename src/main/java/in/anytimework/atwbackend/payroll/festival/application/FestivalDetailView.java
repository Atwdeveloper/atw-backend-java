package in.anytimework.atwbackend.payroll.festival.application;

import java.util.List;

/**
 * One festival with its history and the running vacancies it covers on its date (payroll redesign step 2f).
 *
 * @param coveredVacancies the company's published vacancies running on the festival's date that it covers, by code,
 *                         worked out now; empty for a deleted festival
 * @param history          its adds, changes and delete, oldest first
 */
public record FestivalDetailView(FestivalView festival, List<CoveredVacancy> coveredVacancies,
                                 List<FestivalHistoryRow> history) {
}
