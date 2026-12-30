package in.anytimework.atwbackend.vacancy.application.lookup;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;

/**
 * Which booked workers are on approved leave on a day (payroll redesign step 2h, plan §18 BB-4): a worker on approved
 * leave on the first removed day loses nothing, so the Cancellation Compensation leaves them out. The vacancy module
 * declares this type and the attendance module (which owns leave) implements it, because attendance depends on vacancy
 * and vacancy may not call attendance (a module cycle): the same pattern as payroll's lookups the vacancy module
 * implements.
 */
public interface LeaveOnDayLookup {

    /**
     * The assignments among {@code vacancyApplicationIds} with an approved leave application (APPROVED or
     * SILENTLY_APPROVED) on {@code date}; none when the list is empty.
     */
    Set<UUID> onApprovedLeave(Collection<UUID> vacancyApplicationIds, LocalDate date);
}
