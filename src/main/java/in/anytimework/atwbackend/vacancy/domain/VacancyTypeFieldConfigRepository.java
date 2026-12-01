package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VacancyTypeFieldConfigRepository extends JpaRepository<VacancyTypeFieldConfig, UUID> {

    /** Backs the admin "list all config, grouped by type" endpoint - only ever 28 rows, no pagination needed. */
    List<VacancyTypeFieldConfig> findAllByOrderByVacancyTypeAscFieldKeyAsc();

    /** Every pair always has exactly one row (seeded) - this is how the upsert endpoint locates it. */
    Optional<VacancyTypeFieldConfig> findByVacancyTypeAndFieldKey(VacancyType vacancyType, VacancyTypeFieldKey fieldKey);
}
