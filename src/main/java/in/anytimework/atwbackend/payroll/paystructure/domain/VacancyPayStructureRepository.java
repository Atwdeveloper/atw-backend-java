package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VacancyPayStructureRepository extends JpaRepository<VacancyPayStructure, UUID> {

    /** Every period of one vacancy, oldest first. */
    List<VacancyPayStructure> findByVacancyIdOrderByEffectiveFromAsc(UUID vacancyId);

    /** The period in force on {@code date}: the latest one that started on or before it. */
    Optional<VacancyPayStructure> findFirstByVacancyIdAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID vacancyId, LocalDate date);

    boolean existsByVacancyId(UUID vacancyId);

    /** Every period of several vacancies, oldest first (the batch "starts after" read). */
    List<VacancyPayStructure> findByVacancyIdInOrderByEffectiveFromAsc(Collection<UUID> vacancyIds);

    /**
     * Every period of several vacancies as three plain values (vacancy, start date, Pay Structure version), oldest
     * first: the same rows as {@link #findByVacancyIdInOrderByEffectiveFromAsc}, without loading each period's quote
     * snapshot (a JSON copy of its whole cost quote). Backs the change impact reads of payroll redesign step 2d, which
     * look at every running vacancy's periods to find the Pay Structure version locked for it on a date. A vacancy
     * has at most one period per start date ({@code uq_vacancy_pay_structure_vacancy_from}), so each vacancy's periods
     * come in one fixed order. The caller keeps each IN list to at most 1,000 vacancy ids.
     */
    @Query("select p.vacancyId as vacancyId, p.effectiveFrom as effectiveFrom, "
            + "p.payStructureVersionId as payStructureVersionId from VacancyPayStructure p "
            + "where p.vacancyId in :vacancyIds order by p.effectiveFrom asc")
    List<PeriodVersion> findPeriodVersionsByVacancyIdIn(@Param("vacancyIds") Collection<UUID> vacancyIds);

    /** One period of {@link #findPeriodVersionsByVacancyIdIn}: the Pay Structure version a vacancy uses from a date. */
    interface PeriodVersion {

        UUID getVacancyId();

        LocalDate getEffectiveFrom();

        UUID getPayStructureVersionId();
    }

    /**
     * Every period of several vacancies as five plain values (its id, vacancy, start date, Pay Structure version and
     * change kind), oldest first, without loading each period's quote snapshot. Backs payroll redesign step 2e: a move
     * or lock break builds on each vacancy's latest period, the save checks under its lock that no period was added
     * since, and a cancel looks for a later period of the same vacancies. A vacancy has at most one period per start
     * date ({@code uq_vacancy_pay_structure_vacancy_from}), so each vacancy's periods come in one fixed order. The
     * caller keeps each IN list to at most 1,000 vacancy ids.
     */
    @Query("select p.id as id, p.vacancyId as vacancyId, p.effectiveFrom as effectiveFrom, "
            + "p.payStructureVersionId as payStructureVersionId, p.changeKind as changeKind "
            + "from VacancyPayStructure p where p.vacancyId in :vacancyIds order by p.effectiveFrom asc")
    List<PeriodHead> findPeriodHeadsByVacancyIdIn(@Param("vacancyIds") Collection<UUID> vacancyIds);

    /** One period of {@link #findPeriodHeadsByVacancyIdIn}: which period starts when, on which version, and why. */
    interface PeriodHead {

        UUID getId();

        UUID getVacancyId();

        LocalDate getEffectiveFrom();

        UUID getPayStructureVersionId();

        VacancyPayChangeKind getChangeKind();
    }

    /**
     * The periods a pay terms change added, one per vacancy it changed (payroll redesign step 2e), in no set order;
     * empty once the change was cancelled (its periods are deleted). Uses {@code idx_vacancy_pay_structure_change}.
     */
    List<VacancyPayStructure> findByVacancyPayChangeId(UUID vacancyPayChangeId);

    /**
     * The vacancies a pay terms change added a period to (payroll redesign step 2e), in no set order; empty once the
     * change was cancelled. Only the ids: a cancel of a TYPE move must not load every period's quote snapshot.
     */
    @Query("select p.vacancyId from VacancyPayStructure p where p.vacancyPayChangeId = :changeId")
    List<UUID> findVacancyIdsByVacancyPayChangeId(@Param("changeId") UUID changeId);

    /**
     * Deletes the periods a pay terms change added, when a Super Admin cancels it before its date (payroll redesign
     * step 2e). They were never used for pay: a credit is made only after its day, and {@code payroll_credit}'s
     * RESTRICT foreign key to the periods refuses the delete if one was. The database deletes their values with them
     * ({@code vacancy_pay_component_value} cascades). Pending changes are flushed first; a deleted period loaded
     * earlier in the transaction stays in the persistence context, so don't read it through it afterwards.
     *
     * @return how many periods were deleted
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from VacancyPayStructure p where p.vacancyPayChangeId = :changeId")
    int deleteByVacancyPayChangeId(@Param("changeId") UUID changeId);
}
