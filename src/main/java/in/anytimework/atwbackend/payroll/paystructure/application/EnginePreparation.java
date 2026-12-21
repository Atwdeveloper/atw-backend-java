package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureSpec;

import java.util.List;
import java.util.Objects;

/**
 * A version made safe to run through the engine for Try it (design §6.4, §8.4 step 2): base items that the rules
 * block are removed, so they count as ₹0, and each base problem becomes a note for the result screen.
 *
 * @param sanitizedSpec  the version without its blocked base items
 * @param structureNotes one note per base problem, e.g. {@code … which is not wages. That part counts as ₹0 here,
 *                       and Activate will block it.}
 */
public record EnginePreparation(PayStructureSpec sanitizedSpec, List<String> structureNotes) {

    public EnginePreparation {
        Objects.requireNonNull(sanitizedSpec, "sanitizedSpec");
        structureNotes = List.copyOf(structureNotes);
    }
}
