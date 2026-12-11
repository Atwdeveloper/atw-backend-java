package in.anytimework.atwbackend.faceauth.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface WorkerFaceEnrollmentRepository extends JpaRepository<WorkerFaceEnrollment, UUID> {

    Optional<WorkerFaceEnrollment> findByWorkerId(UUID workerId);

    boolean existsByWorkerId(UUID workerId);

    /** Batch counterpart to {@link #findByWorkerId} - backs {@code FaceAuthService.getEnrollmentDates}. */
    List<WorkerFaceEnrollment> findByWorkerIdIn(Set<UUID> workerIds);

    /** The actual candidate pool for both {@code identify} and the enrollment-time duplicate check - every enrollment not excluded via {@code excludeFromMatching} (see that column's Javadoc on {@link WorkerFaceEnrollment}). */
    List<WorkerFaceEnrollment> findByExcludedFromMatchingAtIsNull();

    /**
     * The 1:1 counterpart to {@link #findByExcludedFromMatchingAtIsNull} - this one worker's
     * enrollment, but only if it's still eligible to be matched against. Backs
     * {@code FaceAuthService.verify}: a worker whose enrollment has been excluded (e.g. soft-deleted,
     * see {@link WorkerFaceEnrollment#getExcludedFromMatchingAt()}'s Javadoc) must be treated the same
     * as "not enrolled at all" for verification purposes, per {@code excludeFromMatching}'s own
     * guarantee that an excluded template "can never again come up as a match" - this query enforces
     * that at the data layer rather than leaving it to the service to remember to check.
     */
    Optional<WorkerFaceEnrollment> findByWorkerIdAndExcludedFromMatchingAtIsNull(UUID workerId);

    /** Plain id projection (never the embedding/quality columns) - every worker with a row here, regardless of exclusion status. Backs {@code FaceAuthService.findEnrolledWorkerIds}. */
    @Query("select e.workerId from WorkerFaceEnrollment e")
    Set<UUID> findAllWorkerIds();
}
