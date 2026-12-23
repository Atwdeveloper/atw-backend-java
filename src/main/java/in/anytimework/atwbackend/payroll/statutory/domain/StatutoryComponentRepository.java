package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface StatutoryComponentRepository extends JpaRepository<StatutoryComponent, UUID> {

    List<StatutoryComponent> findByStatutoryCategoryId(UUID statutoryCategoryId);

    List<StatutoryComponent> findByIdIn(Collection<UUID> ids);
}
