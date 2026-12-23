package in.anytimework.atwbackend.payroll.deduction.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DeductionTypeRepository extends JpaRepository<DeductionType, UUID> {

    /** The whole list in screen order (a small table: a handful of rows). */
    List<DeductionType> findAllByOrderByDisplayOrderAscNameAsc();

    List<DeductionType> findByStatusOrderByDisplayOrderAscNameAsc(ActiveStatus status);

    @Query("select coalesce(max(t.displayOrder), 0) from DeductionType t")
    int maxDisplayOrder();

    /**
     * Serialises adds and edits (the name check and the next display order read the whole list), held until the
     * transaction ends. The unique name index stays the database backstop.
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:key)", nativeQuery = true)
    void acquireWriteLock(@Param("key") long key);
}
