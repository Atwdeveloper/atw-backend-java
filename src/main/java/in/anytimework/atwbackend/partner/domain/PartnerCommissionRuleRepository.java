package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PartnerCommissionRuleRepository extends JpaRepository<PartnerCommissionRule, UUID>,
        JpaSpecificationExecutor<PartnerCommissionRule> {

    /** Friendly pre-check for {@code uq_partner_commission_rule_name} (a unique index on {@code lower(name)}). */
    boolean existsByNameIgnoreCase(String name);

    /** Same as {@link #existsByNameIgnoreCase}, ignoring the rule being renamed itself. */
    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);

    /** The single default rule, if one has been chosen yet - at most one row can match (see V81's partial unique index). */
    Optional<PartnerCommissionRule> findByDefaultRuleTrue();

    /**
     * Locks the row for the rest of the transaction ({@code SELECT ... FOR UPDATE}), so "make default" and
     * "change status" on the same rule run one after the other instead of interleaving - e.g. a rule can
     * never be deactivated at the same moment it is being made the default. Same pattern as
     * {@code DesignationRepository.findByIdForUpdate}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PartnerCommissionRule r where r.id = :id")
    Optional<PartnerCommissionRule> findByIdForUpdate(@Param("id") UUID id);
}
