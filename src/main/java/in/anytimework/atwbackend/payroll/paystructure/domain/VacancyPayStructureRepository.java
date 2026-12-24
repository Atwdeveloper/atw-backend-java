package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;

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
}
