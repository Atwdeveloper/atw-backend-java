package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The published vacancies that still run on or after a date, with the workers assigned to them now (payroll redesign
 * step 2d): payroll counts the vacancies, workers and companies a statutory, Payroll Settings or minimum wage change
 * touches (the change impact previews), quotes those vacancies before and after a minimum wage change, and emails the
 * companies affected (the change notices).
 *
 * <p>A separated interface: payroll declares it and the vacancy module implements it, because payroll may not read
 * vacancies itself (vacancy depends on payroll, and Spring Modulith refuses a cycle). Same pattern as
 * {@link PublishedOvertimeVacancyLookup}.</p>
 */
public interface RunningVacancyLookup {

    /** Every PUBLISHED vacancy whose end date is on or after {@code date}, by vacancy code, with its active assignments' workers. */
    List<RunningVacancy> findPublishedRunningOnOrAfter(LocalDate date);

    /** The quote facts of these vacancies, the same the vacancy's cost preview sends; unknown ids are left out. */
    Map<UUID, VacancyPayFacts> payFacts(Collection<UUID> vacancyIds);

    /**
     * One running vacancy: who posted it, where, for which designation and pay type, its dates and its shift.
     *
     * @param vacancyType     the vacancy's pay type (the vacancy type and the Pay Structure type share constant names)
     * @param activeWorkerIds the workers whose assignment to this vacancy is active now (accepted and not ended, the
     *                        vacancy module's one meaning of an active assignment); empty when nobody is assigned
     */
    record RunningVacancy(UUID vacancyId, String vacancyCode, UUID companyId, UUID companyAddressId, UUID designationId,
                          PayStructureType vacancyType, LocalDate startDate, LocalDate endDate,
                          LocalTime shiftStartTime, LocalTime shiftEndTime, Set<UUID> activeWorkerIds) {

        public RunningVacancy {
            activeWorkerIds = activeWorkerIds == null ? Set.of() : Set.copyOf(activeWorkerIds);
        }
    }
}
