package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.festival.domain.FestivalChangeAction;
import in.anytimework.atwbackend.shared.kernel.ActorRef;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One add, change or delete of a festival (payroll redesign step 2f): what its change notice told the company.
 *
 * @param festivalDate the date the change is about (the new date of a change that moved the festival)
 * @param lines        the change in plain lines
 */
public record FestivalHistoryRow(UUID id, FestivalChangeAction action, LocalDate festivalDate, String title,
                                 List<String> lines, ActorRef changedBy, Instant changedAt) {
}
