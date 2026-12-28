package in.anytimework.atwbackend.masterdata.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CityRepository extends JpaRepository<City, UUID> {

    List<City> findByStateIdOrderByName(UUID stateId);

    /** True only when the city exists AND belongs to the given state - one indexed primary-key probe. */
    boolean existsByIdAndStateId(UUID id, UUID stateId);
}
