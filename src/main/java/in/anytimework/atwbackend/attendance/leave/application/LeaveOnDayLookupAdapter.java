package in.anytimework.atwbackend.attendance.leave.application;

import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationRepository;
import in.anytimework.atwbackend.attendance.leave.domain.LeaveApplicationStatus;
import in.anytimework.atwbackend.vacancy.application.lookup.LeaveOnDayLookup;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Attendance's side of the vacancy module's {@link LeaveOnDayLookup} (payroll redesign step 2h): who is on approved
 * leave (APPROVED or SILENTLY_APPROVED) on a cancelled vacancy's first removed day. One query per call; the vacancy's
 * bookings are its whole list.
 */
@Component
class LeaveOnDayLookupAdapter implements LeaveOnDayLookup {

    private static final List<LeaveApplicationStatus> APPROVED = List.of(LeaveApplicationStatus.APPROVED,
            LeaveApplicationStatus.SILENTLY_APPROVED);

    private final LeaveApplicationRepository leaveApplications;

    LeaveOnDayLookupAdapter(LeaveApplicationRepository leaveApplications) {
        this.leaveApplications = leaveApplications;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> onApprovedLeave(Collection<UUID> vacancyApplicationIds, LocalDate date) {
        if (vacancyApplicationIds.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(leaveApplications.findApplicationIdsOnLeave(vacancyApplicationIds, date, APPROVED));
    }
}
