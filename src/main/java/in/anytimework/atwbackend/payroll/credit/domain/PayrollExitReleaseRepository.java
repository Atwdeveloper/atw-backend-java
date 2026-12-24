package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * The exit markers of Salary assignments ({@link PayrollExitRelease}). Read and write a marker only while holding the
 * assignment's advisory lock ({@link PayrollCreditRepository#lockAssignment}).
 */
public interface PayrollExitReleaseRepository extends JpaRepository<PayrollExitRelease, UUID> {

    /** The assignment's marker; empty while its worker hasn't left (served by its unique key). */
    Optional<PayrollExitRelease> findByVacancyApplicationId(UUID vacancyApplicationId);
}
