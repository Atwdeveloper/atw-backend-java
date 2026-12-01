package in.anytimework.atwbackend.attendance.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface AttendanceSettingRepository extends JpaRepository<AttendanceSetting, UUID> {

    /** Backs {@code AttendanceSettingService.update}'s "already a pending-for-tomorrow row" in-place-correction path. */
    Optional<AttendanceSetting> findByCompanyIdAndEffectiveFrom(UUID companyId, LocalDate effectiveFrom);

    /**
     * The row actually in force as of a given date: the latest one whose {@code effectiveFrom} has
     * arrived - the standard "latest row at or before this date" resolution this codebase uses for every
     * effective-dated table (see {@code PayrollRateRepository}'s identical shape), minus a status filter -
     * see {@link AttendanceSetting}'s own Javadoc for why no status column exists here. Empty when this
     * company has never customized its setting at all (the caller falls back to the platform default).
     */
    Optional<AttendanceSetting> findFirstByCompanyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID companyId, LocalDate asOf);
}
