package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersion;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRate;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryComponentRateRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads the statutory rate rows saved credits point at ({@code payroll_credit_statutory.statutory_component_rate_id}):
 * the row's name, who pays, report field, rate and ceiling as they were in the version the credit used. Batched: one
 * query per table whatever the number of rows. Runs in the caller's transaction.
 */
@Component
public class StatutoryRateReader {

    private final StatutoryComponentRateRepository rates;
    private final StatutoryCategoryVersionRepository versions;
    private final StatutoryCategoryRepository categories;

    public StatutoryRateReader(StatutoryComponentRateRepository rates, StatutoryCategoryVersionRepository versions,
                               StatutoryCategoryRepository categories) {
        this.rates = rates;
        this.versions = versions;
        this.categories = categories;
    }

    /**
     * The statutory components among these rate rows whose row had a monthly wage ceiling (today Employee PF): the rows
     * a worker's running totals cap.
     */
    public List<UUID> ceilingComponentIds(Collection<UUID> rateIds) {
        if (rateIds.isEmpty()) {
            return List.of();
        }
        return rates.findAllById(rateIds).stream()
                .filter(r -> r.getWageCeiling() != null && r.getWageCeiling().signum() > 0)
                .map(StatutoryComponentRate::getStatutoryComponentId)
                .distinct()
                .toList();
    }

    /** Each rate row with its category, keyed by rate id (rows that don't exist are left out). */
    public Map<UUID, RateDetail> details(Collection<UUID> rateIds) {
        if (rateIds.isEmpty()) {
            return Map.of();
        }
        List<StatutoryComponentRate> found = rates.findAllById(rateIds);
        Map<UUID, StatutoryCategoryVersion> versionById = versions.findAllById(found.stream()
                        .map(StatutoryComponentRate::getStatutoryCategoryVersionId).distinct().toList()).stream()
                .collect(Collectors.toMap(StatutoryCategoryVersion::getId, Function.identity()));
        Map<UUID, StatutoryCategory> categoryById = categories.findAllById(versionById.values().stream()
                        .map(StatutoryCategoryVersion::getStatutoryCategoryId).distinct().toList()).stream()
                .collect(Collectors.toMap(StatutoryCategory::getId, Function.identity()));
        Map<UUID, RateDetail> out = new LinkedHashMap<>();
        for (StatutoryComponentRate r : found) {
            StatutoryCategory category = categoryById.get(versionById.get(r.getStatutoryCategoryVersionId())
                    .getStatutoryCategoryId());
            out.put(r.getId(), new RateDetail(r.getId(), r.getStatutoryComponentId(), category.getId(),
                    category.getCode(), category.getName(), r.getName(), r.getPaidBy(), r.getReportField(),
                    r.getRatePercent(), r.getWageCeiling(), r.getRounding()));
        }
        return out;
    }

    /**
     * One statutory rate row as a credit used it.
     *
     * @param wageCeiling the monthly wage ceiling, or {@code null} when the row has none
     * @param rounding    how the row's month total is rounded (step 2c, plan §18 AZ-10)
     */
    public record RateDetail(UUID rateId, UUID statutoryComponentId, UUID categoryId, String categoryCode,
                             String categoryName, String name, PaidBy paidBy, String reportField,
                             BigDecimal ratePercent, BigDecimal wageCeiling, StatutoryRounding rounding) {
    }
}
