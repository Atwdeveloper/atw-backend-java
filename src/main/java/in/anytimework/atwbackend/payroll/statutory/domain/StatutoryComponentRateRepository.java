package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface StatutoryComponentRateRepository extends JpaRepository<StatutoryComponentRate, UUID> {

    /** The rows of several versions in one query (no N+1 when a screen shows many versions). */
    List<StatutoryComponentRate> findByStatutoryCategoryVersionIdIn(Collection<UUID> versionIds);
}
