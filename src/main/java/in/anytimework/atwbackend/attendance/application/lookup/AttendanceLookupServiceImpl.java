package in.anytimework.atwbackend.attendance.application.lookup;

import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
class AttendanceLookupServiceImpl implements AttendanceLookupService {

    private final AttendanceRepository attendances;

    AttendanceLookupServiceImpl(AttendanceRepository attendances) {
        this.attendances = attendances;
    }

    @Override
    public long countDistinctWorkedDays(Collection<UUID> vacancyApplicationIds) {
        if (vacancyApplicationIds.isEmpty()) {
            return 0;
        }
        return attendances.countDistinctAttendanceDateByVacancyApplicationIdInAndStatus(vacancyApplicationIds, AttendanceStatus.PRESENT);
    }
}
