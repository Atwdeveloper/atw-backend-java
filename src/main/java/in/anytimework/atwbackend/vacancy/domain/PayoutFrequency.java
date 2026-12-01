package in.anytimework.atwbackend.vacancy.domain;

/**
 * How often a worker engaged on a {@link Vacancy} is paid out. A Tier 1 locked field (see
 * {@link Vacancy}'s class Javadoc) - fixed for the life of the posting once published, so every
 * worker who joins is paid on the same cadence.
 *
 * <p>Confirmed against the governing spec: exactly these three cadences, no {@code FORTNIGHTLY} -
 * the common payout cadences for daily-wage/gig work in this domain.</p>
 */
public enum PayoutFrequency {
    DAILY,
    WEEKLY,
    MONTHLY
}
