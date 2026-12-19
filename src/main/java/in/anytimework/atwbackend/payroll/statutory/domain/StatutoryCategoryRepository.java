package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface StatutoryCategoryRepository extends JpaRepository<StatutoryCategory, UUID> {

    /** All categories in tab order. A handful of rows, so loading them all is fine. */
    List<StatutoryCategory> findAllByOrderByDisplayOrderAscNameAsc();

    boolean existsByCode(String code);

    /**
     * Takes a Postgres transaction-scoped advisory lock ({@code pg_advisory_xact_lock}). Every statutory write
     * takes the same key, so two Super Admins changing the law at the same moment run one after the other. That
     * keeps the cross-category checks (row names unique across ALL categories, one version per date) correct
     * without row locks. Statutory changes are rare, so one global key costs nothing. Released automatically at
     * COMMIT or ROLLBACK.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireWriteLock(@Param("key") long key);
}
