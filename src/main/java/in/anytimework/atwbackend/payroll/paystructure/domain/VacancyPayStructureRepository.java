package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;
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
}
