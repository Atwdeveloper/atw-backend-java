package in.anytimework.atwbackend.payroll.festival.application;

import java.util.List;

/**
 * What adding or changing a festival did (payroll redesign step 2f).
 *
 * @param changed          {@code false} when a change sent the festival exactly as it was: nothing was saved and no
 *                         notice was sent
 * @param coveredVacancies the running vacancies it covers on its date, by code
 * @param warnings         things to know that didn't stop the save, e.g. a covered vacancy whose pay terms have
 *                         Festival Pay switched off
 */
public record FestivalSaveResult(FestivalView festival, boolean changed, List<CoveredVacancy> coveredVacancies,
                                 List<String> warnings) {
}
