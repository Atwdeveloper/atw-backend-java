package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * A SECOND {@link JpaRepository} over {@link VacancyApplication} (same table, same entity type as
 * {@link VacancyApplicationRepository}) - deliberately separate rather than adding these two methods to
 * that existing interface. Spring Data JPA fully supports more than one repository interface per entity
 * (each is an independent bean; both read/write the same table safely), and this project's own
 * {@code attendance} module is being built concurrently by a separate agent who has already modified
 * {@code VacancyApplicationRepository} this same round - adding methods to that file here risks silently
 * clobbering their in-flight edit. This repository exists ONLY to back
 * {@code vacancy.application.lookup.VacancyScheduleLookupServiceImpl} (the attendance module's narrow
 * cross-module boundary for check-in/check-out scheduling facts and attendance-driven assignment endings -
 * see that class's own Javadoc) - flagged for the developer to fold into
 * {@link VacancyApplicationRepository} during the same later consolidation pass {@code attendance.domain.Attendance}'s
 * own Javadoc already flags for its table-mapping duplication.
 */
public interface VacancyAttendanceAssignmentRepository extends JpaRepository<VacancyApplication, UUID> {

    /**
     * The currently-active assignment (if any) for this exact (vacancy, worker) pair - identical shape to
     * {@code VacancyApplicationRepository#findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull}
     * (re-declared here, not reused, for the same file-collision-avoidance reason as this interface's own
     * class Javadoc). Backs {@code VacancyScheduleLookupServiceImpl#endAssignment}'s lookup of the row to
     * end.
     */
    Optional<VacancyApplication> findByVacancyIdAndWorkerIdAndStatusAndAssignmentEndedAtIsNull(
            UUID vacancyId, UUID workerId, VacancyApplicationStatus status);

    /**
     * Every currently-active assignment's id, across every vacancy - backs the attendance module's
     * on-demand "close out missed days" batch job (it needs to enumerate every assignment that might have
     * an expected-but-missing attendance row). Deliberately unbounded/unpaginated: this is a background/
     * system job, not an end-user-facing listing (same "id-only, system-job" reasoning
     * {@code VacancyApplicationRepository#findIdsByVacancyId} already documents for its own unpaginated
     * finder) - revisit with pagination if the active-assignment count ever grows large enough to matter.
     */
    @Query("select a.id from VacancyApplication a where a.status = :status and a.assignmentEndedAt is null")
    List<UUID> findIdsByStatusAndAssignmentEndedAtIsNull(@Param("status") VacancyApplicationStatus status);
}
