package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Read access to the old pay component catalog ({@code legacy_pay_component}), used only by
 * {@code PayComponentLookupServiceImpl} ({@code findAllById}). Deleted in payroll redesign step 1f.
 */
public interface LegacyPayComponentRepository extends JpaRepository<LegacyPayComponent, UUID> {
}
