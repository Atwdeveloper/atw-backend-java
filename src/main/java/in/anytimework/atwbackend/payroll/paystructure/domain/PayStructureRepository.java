package in.anytimework.atwbackend.payroll.paystructure.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PayStructureRepository extends JpaRepository<PayStructure, UUID> {

    /**
     * Locks the structure row ({@code SELECT ... FOR UPDATE}) until the transaction ends. Step 1 of every draft
     * write (design §5): it makes draft writes on one structure take turns, including start-draft and copy when no
     * draft exists yet, so two of them can never both pass their checks against the same old state.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PayStructure s where s.id = :id")
    Optional<PayStructure> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Step 2 of every draft write (design §5, D16): compare-and-bump the structure's revision (its JPA
     * {@code version}) and stamp who changed the draft and when. Returns 1 when {@code expected} was still the
     * revision, 0 when someone else changed the draft first (the caller answers 409).
     *
     * <p>{@code flushAutomatically} writes pending changes before the UPDATE runs; {@code clearAutomatically} then
     * empties the persistence context, so nothing loaded before this call is managed afterwards (load the draft
     * only after it). It needs the caller's transaction, right after {@link #findByIdForUpdate}; there is no
     * {@code @Transactional} here on purpose, so calling it on its own fails loudly instead of bumping without the
     * lock. In step 1b this is the ONLY writer of {@code pay_structure}.</p>
     *
     * @param now     from the {@code Clock} bean
     * @param auditor from the same {@code AuditorAware} bean that fills {@code created_by}/{@code updated_by}
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PayStructure s set s.version = s.version + 1, s.updatedAt = :now, s.updatedBy = :auditor "
            + "where s.id = :id and s.version = :expected")
    int bumpRevision(@Param("id") UUID id, @Param("expected") long expected, @Param("now") Instant now,
                     @Param("auditor") String auditor);

    /** The global structures (no company, no vacancy): one per type in step 1b. */
    List<PayStructure> findByCompanyIdIsNullAndVacancyIdIsNull();

    /** The global structures in type order: Salary, Daily, Hourly, Piece Rate (the enum's order). */
    default List<PayStructure> findGlobalInTypeOrder() {
        return findByCompanyIdIsNullAndVacancyIdIsNull().stream()
                .sorted(Comparator.comparing(PayStructure::getVacancyType))
                .toList();
    }

    /** The global structure of one type (unique index {@code uq_pay_structure_global_type}). */
    Optional<PayStructure> findByVacancyTypeAndCompanyIdIsNullAndVacancyIdIsNull(PayStructureType vacancyType);
}
