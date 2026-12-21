package in.anytimework.atwbackend.payroll.paystructure.domain;

/**
 * The state of a {@link PayStructureVersion} (plan §8.2). A DRAFT is the only version anyone edits, and a structure
 * has at most one. Activating it makes it ACTIVE from a date, and an ACTIVE version is never edited again: a change
 * is always a new draft. Which ACTIVE version is in force on a date is worked out from the dates (the one with the
 * greatest {@code effectiveFrom} on or before it), so there is no separate "superseded" state.
 */
public enum PayStructureVersionState {
    DRAFT,
    ACTIVE
}
