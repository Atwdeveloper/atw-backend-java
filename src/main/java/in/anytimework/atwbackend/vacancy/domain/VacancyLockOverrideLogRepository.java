package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Phase 2 scope - schema only this phase, see {@link VacancyLockOverrideLog}'s class Javadoc. */
public interface VacancyLockOverrideLogRepository extends JpaRepository<VacancyLockOverrideLog, UUID> {
}
