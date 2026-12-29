package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A company's festival calendar changed on some dates (payroll redesign step 2f, plan §18 AY-6): a festival was added,
 * changed or deleted. Published by the festival service in the transaction that saved the change; attendance listens
 * after it commits and gives back, or draws again, the Earned Leave of the leave days on those dates.
 *
 * <p><b>Stored contract.</b> Spring Modulith's event publication registry saves this class's fully-qualified name and
 * its fields: never rename, move or reshape it without migrating the stored rows. The change row's id keeps each
 * serialized event unique.</p>
 *
 * @param festivalChangeId the {@code payroll_festival_change} row the change saved
 * @param dates            the dates whose festival changed: the festival's date, and its old date when a change moved it
 */
public record FestivalCalendarChangedEvent(UUID festivalChangeId, UUID companyId, Set<LocalDate> dates) {

    public FestivalCalendarChangedEvent {
        Objects.requireNonNull(festivalChangeId, "festivalChangeId");
        Objects.requireNonNull(companyId, "companyId");
        dates = Set.copyOf(Objects.requireNonNull(dates, "dates"));
        if (dates.isEmpty()) {
            throw new IllegalArgumentException("A festival change is about at least one date");
        }
    }
}
