package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Collection;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Vacancy → payroll (plan §8.1, §8.2 flow 4): a vacancy's pay terms. Payroll owns the rule; the vacancy module sends
 * the facts and never works out pay itself, so the cost box, publish and payroll can never disagree.
 *
 * <p>Every method that checks input throws {@code BusinessRuleException} (HTTP 422) with one field error per problem,
 * like Try it: a value outside its limits or not a company choice, a shift with no paid hours, no Pay Structure
 * version in force, no minimum wage for the state and skill category, or a missing setting.</p>
 */
public interface VacancyPayTermsService {

    /**
     * The draft check run when a vacancy is saved: every value must be a company choice of the version in force
     * today, inside its limits, and {@code overtimeAllowed} needs an active Overtime Pay in that version (plan §18
     * AJ-5; Piece Rate has none). Field names are {@code payValues[i].value} / {@code payValues[i].startsAfterHours} /
     * {@code overtimeAllowed}. With no values and overtime off nothing is read, so a draft can be saved before any
     * Pay Structure version is in force.
     */
    void checkDraftPayTerms(PayStructureType vacancyType, List<VacancyPayValue> payValues, boolean overtimeAllowed);

    /** A quote on the version, settings and law in force today, without saving anything. */
    VacancyPayQuote preview(VacancyPayFacts facts);

    /**
     * A published vacancy's quote today: its locked version and values (the period in force today), with today's
     * law, settings and minimum wage, and the vacancy's current pay rate (it may have gone up since publish).
     * {@link VacancyPayFacts#payValues()} is ignored.
     */
    VacancyPayQuote previewLocked(UUID vacancyId, VacancyPayFacts facts);

    /**
     * Publish: quotes the vacancy on today's version and refuses (422) while the quote has any block; otherwise
     * saves the first period of its pay terms with the complete values and the quote, and returns the quote. Runs in
     * the caller's transaction, so a later refusal by the caller undoes the save too.
     */
    VacancyPayQuote lockAtPublish(UUID vacancyId, VacancyPayFacts facts, UUID adminId);

    /**
     * The overtime "starts after" hours in force for the vacancy on {@code date}; empty when it has no pay terms on
     * that date or its locked version has no active Overtime Pay (Piece Rate).
     */
    OptionalInt overtimeStartsAfterHours(UUID vacancyId, LocalDate date);

    /**
     * {@link #overtimeStartsAfterHours(UUID, LocalDate)} for many vacancies in a few queries (the Payroll Settings
     * change warning, payroll redesign step 1h-4): the hours in force on {@code date}, or for a vacancy whose pay terms
     * start after {@code date}, the hours of its first period. A vacancy with no such hours is left out.
     */
    Map<UUID, Integer> overtimeStartsAfterHours(Collection<UUID> vacancyIds, LocalDate date);

    /**
     * One shift's paid time in whole minutes (plan §18 AJ-7): start to end (an end at or before the start is the next
     * day) minus the lunch break when it is unpaid. Every Daily, Hourly and Piece Rate quote's {@code payableHours} is
     * this figure in hours (a Salary quote's is {@code null}). It reads no setting, rate or version, so it never fails;
     * it is 0 or less for a nonsense shift (the caller refuses that).
     */
    long paidMinutesPerShift(LocalTime shiftStartTime, LocalTime shiftEndTime, int lunchDurationMinutes, boolean lunchPaid);
}
