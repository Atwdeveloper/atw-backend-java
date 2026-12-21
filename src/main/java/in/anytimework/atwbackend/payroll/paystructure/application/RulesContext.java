package in.anytimework.atwbackend.payroll.paystructure.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Everything outside the version itself that the rule checker needs (design §6.2). The checker is pure: it never
 * reads the database or the clock, so the service (PayStructureLoader) gathers these facts once and passes them in.
 * That keeps every rule unit-testable and makes Save, validate, Copy and Activate see exactly the same facts.
 *
 * @param today        today's date in IST (from the {@code Clock} bean); Activate's "today or later" rule uses it
 * @param categories   EVERY statutory category, active or not, with its law status for the date the check is about
 *                     (today for Save, the effective date for Activate). An empty list makes every tick "unknown",
 *                     so the loader must always pass the full list.
 * @param nameHistory  every name every identity had in every ACTIVE version of this structure, never the draft
 *                     (design §6.2): V3 / {@code NAME_TAKEN_OTHER_VERSION} reads it
 * @param limits       the legal limits as of the date the check is about; a {@code null} value inside means "missing"
 * @param latestActive the ACTIVE version with the latest effective date, or {@code null} when there is none (D5)
 */
public record RulesContext(LocalDate today, List<CategoryRef> categories, List<HistoricName> nameHistory,
                           LegalLimits limits, LatestActive latestActive) {

    public RulesContext {
        Objects.requireNonNull(today, "today");
        categories = categories == null ? List.of() : List.copyOf(categories);
        nameHistory = nameHistory == null ? List.of() : List.copyOf(nameHistory);
        limits = limits == null ? LegalLimits.none() : limits;
    }

    /** The category with this id, if it exists. */
    public Optional<CategoryRef> category(UUID categoryId) {
        return categories.stream().filter(c -> c.id().equals(categoryId)).findFirst();
    }

    /** Whether a statutory category with this id exists. */
    public boolean knowsCategory(UUID categoryId) {
        return category(categoryId).isPresent();
    }
}
