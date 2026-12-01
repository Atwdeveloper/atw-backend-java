package in.anytimework.atwbackend.attendance.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LeaveApplicationRepository extends JpaRepository<LeaveApplication, UUID> {

    Optional<LeaveApplication> findByVacancyApplicationIdAndLeaveDate(UUID vacancyApplicationId, LocalDate leaveDate);

    /** Backs {@code LeaveApplicationService.hasApprovedOrPendingLeave} - "is this date covered by a leave application that is not (yet, or ever) rejected". */
    boolean existsByVacancyApplicationIdAndLeaveDateAndStatusNot(UUID vacancyApplicationId, LocalDate leaveDate, LeaveApplicationStatus excludedStatus);

    Page<LeaveApplication> findByVacancyApplicationId(UUID vacancyApplicationId, Pageable pageable);

    /** Every still-undecided application whose shift date has now arrived (or passed) - backs the silent-approval resolver's "no response within the window" sweep. */
    List<LeaveApplication> findByStatusAndLeaveDateLessThanEqual(LeaveApplicationStatus status, LocalDate asOf);

    /** Locked single-row read for {@code decide}/{@code resolveSilentApproval} - serializes a concurrent double-decision on the same application (e.g. two admins deciding it at once, or a decision racing the silent-approval sweep). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from LeaveApplication l where l.id = :id")
    Optional<LeaveApplication> findByIdForUpdate(@Param("id") UUID id);
}
