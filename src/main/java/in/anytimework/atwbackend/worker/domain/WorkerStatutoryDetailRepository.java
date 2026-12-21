package in.anytimework.atwbackend.worker.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkerStatutoryDetailRepository extends JpaRepository<WorkerStatutoryDetail, UUID> {

    Optional<WorkerStatutoryDetail> findByWorkerId(UUID workerId);

    boolean existsByUanNumberHashAndWorkerIdNot(String uanNumberHash, UUID workerId);

    boolean existsByEsicNumberHashAndWorkerIdNot(String esicNumberHash, UUID workerId);

    /** Several workers' statutory numbers in one query (decrypted on load). */
    List<WorkerStatutoryDetail> findByWorkerIdIn(Collection<UUID> workerIds);

    /**
     * Whether the worker has a UAN and an ESIC number on file, as {@code [hasUan, hasEsic]}; no row means neither. Only
     * checks for a value, so nothing is decrypted.
     */
    @Query("select case when d.uanNumber is not null then true else false end, "
            + "case when d.esicNumber is not null then true else false end "
            + "from WorkerStatutoryDetail d where d.workerId = :workerId")
    List<Object[]> findNumbersOnFile(@Param("workerId") UUID workerId);
}
