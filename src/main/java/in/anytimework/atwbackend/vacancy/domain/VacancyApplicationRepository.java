package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Phase 2 scope - schema only this phase, see {@link VacancyApplication}'s class Javadoc. Deliberately
 * bare (no finder methods added speculatively ahead of the real workflow being confirmed) - plain
 * {@link JpaRepository} already gives Phase 2 everything a first service implementation needs to
 * start from.
 */
public interface VacancyApplicationRepository extends JpaRepository<VacancyApplication, UUID> {
}
