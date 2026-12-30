package in.anytimework.atwbackend.payroll.cancellation.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CancellationChargeShareRepository extends JpaRepository<CancellationChargeShare, UUID> {

    /** A charge's shares (the reader sorts them by worker). */
    List<CancellationChargeShare> findByChargeId(UUID chargeId);

    long countByChargeId(UUID chargeId);
}
