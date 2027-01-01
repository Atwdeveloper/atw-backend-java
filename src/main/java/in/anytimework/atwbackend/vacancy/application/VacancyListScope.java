package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;

import java.util.EnumSet;
import java.util.Set;

/**
 * Which part of the vacancy list to show (2 Jan 2027 hardening, plan §18 BC-4): the vacancies still in play, or the
 * finished ones. Combined with the {@code status} filter as an AND. When the caller names no scope, the list shows
 * {@link #CURRENT} unless a {@code status} filter is given, which then applies alone (so {@code ?status=CANCELLED}
 * keeps working).
 */
public enum VacancyListScope {

    /** Drafts and published vacancies: the default list. */
    CURRENT(EnumSet.of(VacancyStatus.DRAFT, VacancyStatus.PUBLISHED)),

    /** Finished vacancies: expired (ran to the end date) and cancelled. */
    HISTORY(EnumSet.of(VacancyStatus.EXPIRED, VacancyStatus.CANCELLED)),

    /** Every vacancy, whatever its status. */
    ALL(EnumSet.allOf(VacancyStatus.class));

    private final Set<VacancyStatus> statuses;

    VacancyListScope(Set<VacancyStatus> statuses) {
        this.statuses = statuses;
    }

    /** The statuses this scope shows. */
    public Set<VacancyStatus> statuses() {
        return EnumSet.copyOf(statuses);
    }
}
