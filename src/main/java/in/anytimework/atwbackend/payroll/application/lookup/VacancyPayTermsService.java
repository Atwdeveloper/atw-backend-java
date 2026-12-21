package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.time.LocalDate;
import java.util.List;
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
     * today, inside its limits. Field names are {@code payValues[i].value} / {@code payValues[i].startsAfterHours}.
     */
    void checkPayValues(PayStructureType vacancyType, List<VacancyPayValue> payValues);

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
}
