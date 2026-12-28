package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.PublishedOvertimeVacancyLookup;
import in.anytimework.atwbackend.vacancy.domain.VacancyRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * This module's side of payroll's {@link PublishedOvertimeVacancyLookup} (payroll redesign step 1h-4) - see that
 * interface's Javadoc for why vacancy supplies the implementation of a type payroll declares.
 */
@Component
class PublishedOvertimeVacancyLookupAdapter implements PublishedOvertimeVacancyLookup {

    private final VacancyRepository vacancies;

    PublishedOvertimeVacancyLookupAdapter(VacancyRepository vacancies) {
        this.vacancies = vacancies;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OvertimeVacancy> findPublishedWithOvertimeRunningOnOrAfter(LocalDate date) {
        return vacancies.findPublishedWithOvertimeEndingOnOrAfter(Objects.requireNonNull(date, "date")).stream()
                .map(row -> new OvertimeVacancy(row.getId(), row.getVacancyCode(), row.getShiftStartTime(),
                        row.getShiftEndTime()))
                .toList();
    }
}
