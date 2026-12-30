package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Vacancy → payroll: the money side of cancelling or shortening a published vacancy (payroll redesign step 2h, plan
 * §4.7, §18 BB). The vacancy module decides the dates and who is booked; payroll owns the rule and the record, so the
 * preview and the confirm can never disagree. Compensation, not wages: no statutory, no deductions, never a credit.
 *
 * <p>Every method that checks input throws {@code BusinessRuleException} (HTTP 422) for a missing setting.</p>
 */
public interface CancellationCompensationService {

    /** Works out the charge on the settings in force today, saving nothing (the preview). */
    CancellationQuote quote(CancellationQuoteRequest request);

    /** The confirm already saved under this request id, if any: a repeated confirm finds it and changes nothing. */
    Optional<CancellationRecord> findByRequestId(UUID requestId);

    /**
     * Saves a confirmed charge, worked out again on the request's facts, with one share per worker charged. The caller
     * holds the vacancy's row lock and has checked that the request id is new.
     */
    CancellationRecord record(CancellationRecordRequest request);

    /**
     * Whether a confirmed cancel or shorten cut this vacancy short between {@code from} and {@code to} (both included;
     * {@code null} = no limit on that side), voided ones included: a void cancels the charge, never the change.
     * Attendance pays an unpaid trial the vacancy's early end stopped while the worker was booked (plan §18 BB-6).
     */
    boolean cutShortBetween(UUID vacancyId, Instant from, Instant to);
}
