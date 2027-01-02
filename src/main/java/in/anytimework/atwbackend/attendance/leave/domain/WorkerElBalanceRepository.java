package in.anytimework.atwbackend.attendance.leave.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface WorkerElBalanceRepository extends JpaRepository<WorkerElBalance, UUID> {

    Optional<WorkerElBalance> findByWorkerIdAndCompanyId(UUID workerId, UUID companyId);

    /** Locked read for {@code consume}/{@code setAccruedDays} - serializes two concurrent draws against the same worker-at-company balance (e.g. two leave approvals resolving at once). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from WorkerElBalance b where b.workerId = :workerId and b.companyId = :companyId")
    Optional<WorkerElBalance> findByWorkerIdAndCompanyIdForUpdate(@Param("workerId") UUID workerId, @Param("companyId") UUID companyId);
}
