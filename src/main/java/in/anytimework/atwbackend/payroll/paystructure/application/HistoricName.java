package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentNameHistory;

import java.util.Objects;
import java.util.UUID;

/**
 * One name one component identity had in one ACTIVE version of this structure (design §6.2). The rule "a name
 * belongs to one component for good" (V3) compares a new name with these, so reports never mix two components.
 *
 * @param normalizedName the comparison key ({@link PayText#normalizeName}); computed from {@code nameAsStored} when
 *                       {@code null} is passed, so callers can't compare with a differently normalised key
 * @param nameAsStored   the name exactly as it was saved, for messages
 */
public record HistoricName(UUID componentId, int versionNo, String normalizedName, String nameAsStored) {

    public HistoricName {
        Objects.requireNonNull(componentId, "componentId");
        Objects.requireNonNull(nameAsStored, "nameAsStored");
        if (normalizedName == null) {
            normalizedName = PayText.normalizeName(nameAsStored);
        }
    }

    /** Builds the entry from the repository projection {@code findActiveNameHistory}. */
    public static HistoricName of(ComponentNameHistory history) {
        return new HistoricName(history.componentId(), history.versionNo(),
                PayText.normalizeName(history.name()), history.name());
    }
}
