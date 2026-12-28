package in.anytimework.atwbackend.partner.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerRuleAssignmentRepository extends JpaRepository<PartnerRuleAssignment, UUID> {

    /**
     * The partner's rule on {@code date}: the latest row with the given status (always ACTIVE in practice) that
     * started on or before that date. Served by {@code uq_partner_rule_assignment_active_date}.
     */
    Optional<PartnerRuleAssignment> findFirstByPartnerIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID partnerId, ActiveStatus status, LocalDate date);

    Optional<PartnerRuleAssignment> findByPartnerIdAndStatusAndEffectiveFrom(UUID partnerId, ActiveStatus status,
                                                                             LocalDate effectiveFrom);

    List<PartnerRuleAssignment> findByPartnerIdOrderByEffectiveFromDescCreatedAtDesc(UUID partnerId);

    Optional<PartnerRuleAssignment> findByIdAndPartnerId(UUID id, UUID partnerId);

    /**
     * For every partner whose status is not {@code excludedStatus}: which rule is in effect on {@code date},
     * counted per rule - the whole calculation runs inside PostgreSQL in one query. {@code DISTINCT ON}
     * keeps only the first row per partner after sorting by {@code effective_from DESC}, i.e. the latest
     * assignment that started on or before the date. The aliases are quoted so PostgreSQL keeps their case
     * for {@link PartnerRuleCount}.
     */
    @Query(value = """
            SELECT current_rule.commission_rule_id AS "ruleId", COUNT(*) AS "partnerCount"
            FROM (
                SELECT DISTINCT ON (a.partner_id) a.partner_id, a.commission_rule_id
                FROM partner_rule_assignment a
                JOIN partner p ON p.id = a.partner_id
                WHERE a.status = 'ACTIVE' AND a.effective_from <= :date AND p.status <> :excludedStatus
                ORDER BY a.partner_id, a.effective_from DESC
            ) current_rule
            GROUP BY current_rule.commission_rule_id
            """, nativeQuery = true)
    List<PartnerRuleCount> countPartnersByRuleOn(@Param("date") LocalDate date,
                                                 @Param("excludedStatus") String excludedStatus);

    /**
     * Partners (status not {@code excludedStatus}) that already have an ACTIVE change starting exactly on
     * {@code date} to a rule other than {@code ruleId} - a new row for the same date would break
     * {@code uq_partner_rule_assignment_active_date}, so applying {@code ruleId} on that date skips them.
     */
    @Query(value = """
            SELECT COUNT(*)
            FROM partner_rule_assignment a
            JOIN partner p ON p.id = a.partner_id
            WHERE a.status = 'ACTIVE' AND a.effective_from = :date AND a.commission_rule_id <> :ruleId
              AND p.status <> :excludedStatus
            """, nativeQuery = true)
    long countSameDateConflicts(@Param("date") LocalDate date, @Param("ruleId") UUID ruleId,
                                @Param("excludedStatus") String excludedStatus);
}
