package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StatutoryCategoryVersionRepository extends JpaRepository<StatutoryCategoryVersion, UUID> {

    /** Every live version of every category (a few dozen rows at most): one query for the whole list screen. */
    List<StatutoryCategoryVersion> findByStatus(StatutoryVersionStatus status);

    /** One category's full history, newest first, cancelled versions included. */
    List<StatutoryCategoryVersion> findByStatutoryCategoryIdOrderByEffectiveFromDescCreatedAtDesc(UUID statutoryCategoryId);

    /**
     * For the old-engine adapter ({@code PayrollRateLookupService}, deleted in step 1f): the version of category
     * {@code code} in force on {@code asOf} and the settings of its row at {@code displayOrder} in that version.
     * Empty when no live version is in force on that date. One indexed query per rate, as before step 1c.
     */
    @Query(value = """
            SELECT v.category_active AS "categoryActive", sc.id AS "componentId", cr.active AS "rowActive",
                   cr.rate_percent AS "ratePercent", cr.wage_ceiling AS "wageCeiling"
              FROM statutory_category c
              JOIN statutory_category_version v ON v.statutory_category_id = c.id
              LEFT JOIN statutory_component sc
                     ON sc.statutory_category_id = c.id AND sc.display_order = :displayOrder
              LEFT JOIN statutory_component_rate cr
                     ON cr.statutory_category_version_id = v.id AND cr.statutory_component_id = sc.id
             WHERE c.code = :code AND v.status = 'ACTIVE' AND v.effective_from <= :asOf
             ORDER BY v.effective_from DESC
             LIMIT 1
            """, nativeQuery = true)
    Optional<LegacyStatutoryRateRow> findLegacyRate(@Param("code") String code,
                                                    @Param("displayOrder") int displayOrder,
                                                    @Param("asOf") LocalDate asOf);
}
