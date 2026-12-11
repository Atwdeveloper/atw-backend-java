package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Phase 2 scope - schema only this phase, see {@link VacancyCancellationTier}'s class Javadoc. */
public interface VacancyCancellationTierRepository extends JpaRepository<VacancyCancellationTier, UUID> {
}
