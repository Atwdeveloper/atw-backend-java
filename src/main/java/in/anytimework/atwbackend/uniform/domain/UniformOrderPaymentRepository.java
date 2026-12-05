package in.anytimework.atwbackend.uniform.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UniformOrderPaymentRepository extends JpaRepository<UniformOrderPayment, UUID> {

    Optional<UniformOrderPayment> findByOrderId(UUID orderId);
}
