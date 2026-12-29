package in.anytimework.atwbackend.payroll.festival.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** The festivals' history ({@code payroll_festival_change}, V97; payroll redesign step 2f). */
public interface PayrollFestivalChangeRepository extends JpaRepository<PayrollFestivalChange, UUID> {

    /** One festival's history, oldest first. Backed by {@code idx_payroll_festival_change_festival}. */
    List<PayrollFestivalChange> findByFestivalIdOrderByCreatedAtAsc(UUID festivalId);
}
