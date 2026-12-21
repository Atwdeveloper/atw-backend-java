package in.anytimework.atwbackend.payroll.paystructure.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VacancyPayComponentValueRepository extends JpaRepository<VacancyPayComponentValue, UUID> {

    List<VacancyPayComponentValue> findByVacancyPayStructureId(UUID vacancyPayStructureId);

    List<VacancyPayComponentValue> findByVacancyPayStructureIdIn(Collection<UUID> vacancyPayStructureIds);
}
