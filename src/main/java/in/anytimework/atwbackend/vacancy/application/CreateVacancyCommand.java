package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Everything {@code VacancyService.create} needs to persist a new {@code DRAFT} vacancy - every field
 * on {@link in.anytimework.atwbackend.vacancy.domain.Vacancy} that is known at creation time, i.e.
 * every field except the system-assigned ones ({@code vacancyCode} is server-generated, {@code status}
 * always starts {@code DRAFT}, {@code headcountFilled} always starts 0, and
 * {@code firstApplicantAt}/{@code publishedAt} stay {@code null} until
 * {@link in.anytimework.atwbackend.vacancy.domain.Vacancy#publish}). {@code payValues} are the company's picks for
 * the Pay Structure's Benefits and Extra Pay, checked by payroll's {@code VacancyPayTermsService.checkDraftPayTerms}
 * (with {@code overtimeAllowed}). There is no payout frequency: the service copies it from the type's rule.
 *
 * <p>Deliberately lighter validation than {@link UpdateVacancyCommand}: while {@code DRAFT}, no lock
 * tier applies at all - see {@code VacancyService.create}'s Javadoc for the exact, small set of checks
 * actually performed (company active, address belongs to company, designation exists). Plain structural
 * rules ({@code headcountRequired > 0}, {@code payRate > 0}, {@code endDate >= startDate}) are
 * deliberately NOT re-checked here - those are Bean Validation annotations on the eventual wire-level
 * request DTO (not yet built this round), same division of responsibility as
 * {@code company.application.CreateCompanyCommand}.</p>
 *
 * <p>{@code weekOffDays} is a {@link List} of raw {@link java.time.DayOfWeek} constant names (e.g.
 * {@code "SUNDAY"}), not yet validated at this point - {@code VacancyService} validates the format
 * before ever touching the entity (see {@link in.anytimework.atwbackend.vacancy.domain.Vacancy}'s class
 * Javadoc: "validated as such at the service layer, not by this entity"). A {@link List}, not the
 * entity's own raw {@code String[]}, because a record component backed by an array silently gets
 * identity-based {@code equals()}/{@code hashCode()} instead of a structural one - there is no reason to
 * leave that trap in a record meant to be compared in tests.</p>
 */
public record CreateVacancyCommand(
        UUID companyId,
        UUID companyAddressId,
        UUID designationId,
        VacancyType vacancyType,
        int headcountRequired,
        BigDecimal payRate,
        LocalDate startDate,
        LocalDate endDate,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        int lunchDurationMinutes,
        boolean lunchPaid,
        boolean foodProvided,
        List<String> weekOffDays,
        boolean overtimeAllowed,
        List<VacancyPayValue> payValues,
        boolean transportSafetyConfirmed,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        BigDecimal minimumRating
) {
    public CreateVacancyCommand {
        payValues = payValues == null ? List.of() : List.copyOf(payValues);
    }
}
