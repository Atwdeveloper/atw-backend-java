package in.anytimework.atwbackend.masterdata.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MinimumWageRateRepository extends JpaRepository<MinimumWageRate, UUID>, JpaSpecificationExecutor<MinimumWageRate> {

    /** Matches the partial unique index (ACTIVE rows only) - see V20's migration comment. */
    boolean existsByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(
            UUID stateId, UUID skillCategoryId, LocalDate effectiveFrom, ActiveStatus status);

    /**
     * The row of a (state, skill category) pair with this status on exactly this date. For ACTIVE there is at most
     * one, by the same partial unique index as {@link #existsByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus}: a
     * late government notice for that date replaces it (payroll redesign step 2d, AS-34).
     */
    Optional<MinimumWageRate> findByStateIdAndSkillCategoryIdAndEffectiveFromAndStatus(
            UUID stateId, UUID skillCategoryId, LocalDate effectiveFrom, ActiveStatus status);

    /**
     * The applicable version as of a date: the latest active row whose effective_from has arrived.
     * Unrelated to the admin list() endpoint's filtering - this resolves a single currently-in-force
     * rate (used by {@code MinimumWageRateLookupServiceImpl} and the {@code GET .../effective}
     * endpoint), not a filtered page of history rows.
     */
    Optional<MinimumWageRate> findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
            UUID stateId, UUID skillCategoryId, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The next version after a date: the earliest row with this status whose effective_from is strictly later. Backs
     * the preview's "a later rate already starts" warning and {@code MinimumWageRateLookupService.nextActiveFrom}
     * (payroll redesign step 2d).
     */
    Optional<MinimumWageRate> findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
            UUID stateId, UUID skillCategoryId, ActiveStatus status, LocalDate effectiveFrom);

    /**
     * The ids of every row of one (state, skill category) pair, whatever its status, oldest date first. A payroll
     * credit pins the rate row it was worked out with, so these are what payroll matches credits against when it
     * counts the credits a late notice touches ({@code MinimumWageRateLookupService.rateIdsOf}, step 2d).
     */
    @Query("SELECT r.id FROM MinimumWageRate r WHERE r.stateId = :stateId AND r.skillCategoryId = :skillCategoryId "
            + "ORDER BY r.effectiveFrom, r.createdAt")
    List<UUID> findIdsOfPair(@Param("stateId") UUID stateId, @Param("skillCategoryId") UUID skillCategoryId);

    /**
     * The id of the single current row (same "latest ACTIVE row with effective_from &lt;= asOf" rule as
     * {@link #findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc}
     * above) for EVERY (state, skill category) pair at once - backs the admin "current rate per pair"
     * listing, as opposed to that single-pair method. {@code DISTINCT ON} has no JPQL/HQL equivalent,
     * hence native. Its {@code ORDER BY} is column-for-column the same as the partial unique index
     * {@code uq_minimum_wage_rate_state_category_effective_active (state_id, skill_category_id,
     * effective_from) WHERE status='ACTIVE'} (see V20's migration comment, which already calls out
     * this exact column order as serving "the latest effective version" query pattern) - Postgres can
     * walk that index directly (forward on state_id/skill_category_id, backward on effective_from
     * within each group) rather than sorting the whole table.
     */
    @Query(value = """
            SELECT DISTINCT ON (state_id, skill_category_id) id
            FROM minimum_wage_rate
            WHERE status = 'ACTIVE' AND effective_from <= :asOf
            ORDER BY state_id, skill_category_id, effective_from DESC
            """, nativeQuery = true)
    List<UUID> findCurrentRateIds(@Param("asOf") LocalDate asOf);

    // The old findByStateId/findBySkillCategoryId/findByStateIdAndSkillCategoryId/findAll 4-way
    // branch used by MinimumWageRateService.list() is gone - replaced by JpaSpecificationExecutor
    // above, built via MinimumWageRateSpecifications + Specifications.allOf(). Confirmed unused
    // elsewhere (grepped the whole src/main tree) before removal, per this module's lookup-service gotcha.
}
