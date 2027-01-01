package in.anytimework.atwbackend.vacancy.application.lookup;

/**
 * Ends the vacancies that ran to their end date (2 Jan 2027 hardening, plan §18 BC-5): the attendance nightly job's
 * "Expire" step, right after its payroll walk. Nothing else calls it.
 *
 * <p>A published vacancy expires once its end date has passed and its last shift's check-out has closed (the end
 * date's shift end plus the check-out window, the one rule attendance and the publish check use): a day shift ending
 * at 18:00 on 10 Jan expires in the night of 11 Jan, a night shift ending at 06:00 on 11 Jan in the night of 12 Jan, so
 * nobody is cut off mid-shift. It also waits until the payroll walk has settled every active booking (the walk's
 * attendance close-out, which records a last absence or a day-1 no-show, visits only active bookings). Then it becomes {@code EXPIRED}, every active booking ends with {@code VACANCY_ENDED} (a
 * Salary worker's Pending pay is released, like any exit), no refill starts and its open refill signal closes. A
 * cancelled vacancy whose kept day is over has its bookings ended the same way with {@code VACANCY_CANCELLED}; it stays
 * {@code CANCELLED}. Each vacancy is one transaction under its row lock, so a failure leaves the others done; a run is
 * safe to repeat.</p>
 */
public interface VacancyExpiryService {

    /**
     * Expires every vacancy that is due now.
     *
     * @return what the run did
     * @throws IllegalStateException when a vacancy failed; the others were still handled, and the next run tries it again
     */
    ExpiryRun expireDue();

    /**
     * One run's counts.
     *
     * @param expired       vacancies that became EXPIRED
     * @param bookingsEnded bookings ended (of expired vacancies and of cancelled ones whose kept day is over)
     * @param waiting       vacancies past their end date whose last check-out hasn't closed yet, or with a booking the
 *                      payroll walk hasn't settled yet (tried again the next night)
     */
    record ExpiryRun(int expired, int bookingsEnded, int waiting) {
    }
}
