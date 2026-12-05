package in.anytimework.atwbackend.uniform.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface UniformItemRepository extends JpaRepository<UniformItem, UUID>, JpaSpecificationExecutor<UniformItem> {

    boolean existsByDressTypeIdAndName(UUID dressTypeId, String name);

    boolean existsByDressTypeIdAndNameAndIdNot(UUID dressTypeId, String name, UUID id);
}
