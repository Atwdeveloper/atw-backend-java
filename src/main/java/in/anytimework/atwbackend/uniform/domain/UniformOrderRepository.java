package in.anytimework.atwbackend.uniform.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UniformOrderRepository extends JpaRepository<UniformOrder, UUID>, JpaSpecificationExecutor<UniformOrder> {

    /** Locked read for every status-transition method - serializes two concurrent transition attempts on the same order (e.g. a double-click Approve), same pattern as {@code VacancyRepository#findByIdForUpdate}. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from UniformOrder o where o.id = :id")
    Optional<UniformOrder> findByIdForUpdate(@Param("id") UUID id);
}
