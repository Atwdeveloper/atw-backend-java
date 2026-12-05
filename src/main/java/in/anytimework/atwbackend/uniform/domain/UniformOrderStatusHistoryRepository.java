package in.anytimework.atwbackend.uniform.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface UniformOrderStatusHistoryRepository extends JpaRepository<UniformOrderStatusHistory, UUID> {

    List<UniformOrderStatusHistory> findByOrderIdOrderByCreatedAtDesc(UUID orderId);
}
