package in.anytimework.atwbackend.masterdata.application;

import in.anytimework.atwbackend.masterdata.application.lookup.MinimumWageImpact;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The impact preview of a new minimum wage rate, before saving it (payroll redesign step 2d): the same checks as the
 * save, what changes in words, the warnings, and who it touches. Nothing is saved.
 *
 * @param effectiveFrom  the date the new rate starts
 * @param lateNotice     whether it is a late government notice (its date has already started)
 * @param rateBefore     the rate in force on that date until now (the replaced row's rate when it replaces one);
 *                       {@code null} when no rate was in force
 * @param rateAfter      the new minimum daily wage
 * @param replacesRateId the ACTIVE row of the same date a late notice replaces, or {@code null}
 * @param changes        what changes, in plain words (one line)
 * @param warnings       things to know before saving; they never block
 * @param impact         who the change touches; {@code null} when no {@code MinimumWageImpactPort} is present
 */
public record MinimumWageRatePreviewView(UUID stateId, String stateName, UUID skillCategoryId, String skillCategoryName,
                                         LocalDate effectiveFrom, boolean lateNotice, BigDecimal rateBefore,
                                         BigDecimal rateAfter, UUID replacesRateId, List<String> changes,
                                         List<String> warnings, MinimumWageImpact impact) {

    public MinimumWageRatePreviewView {
        changes = List.copyOf(changes);
        warnings = List.copyOf(warnings);
    }
}
