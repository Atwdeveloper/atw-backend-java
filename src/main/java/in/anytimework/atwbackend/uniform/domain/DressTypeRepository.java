package in.anytimework.atwbackend.uniform.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface DressTypeRepository extends JpaRepository<DressType, UUID>, JpaSpecificationExecutor<DressType> {

    boolean existsByName(String name);

    boolean existsByNameAndIdNot(String name, UUID id);
}
