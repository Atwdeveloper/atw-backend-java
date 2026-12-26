package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The running vacancies one payroll change reaches (payroll redesign step 2d), worked out by
 * {@link ChangeImpactService}: the impact previews count them, and the change notices email their companies.
 *
 * @param countedOn the change's start date: every vacancy here is published and ends on or after it
 * @param scope     which running vacancies the change reaches, in plain words (the preview shows it)
 * @param vacancies the vacancies, in the order the running-vacancy lookup gives them (by vacancy code), each with the
 *                  workers assigned to it today
 */
public record AffectedVacancies(LocalDate countedOn, String scope, List<RunningVacancy> vacancies) {

    public AffectedVacancies {
        Objects.requireNonNull(countedOn, "countedOn");
        Objects.requireNonNull(scope, "scope");
        vacancies = vacancies == null ? List.of() : List.copyOf(vacancies);
    }

    /** The different workers assigned to these vacancies today: a worker on two of them counts once. */
    public Set<UUID> workers() {
        Set<UUID> workers = new LinkedHashSet<>();
        for (RunningVacancy vacancy : vacancies) {
            workers.addAll(vacancy.activeWorkerIds());
        }
        return Collections.unmodifiableSet(workers);
    }

    /** The different companies that posted these vacancies, in the order of their first vacancy here. */
    public Set<UUID> companyIds() {
        return Collections.unmodifiableSet(byCompany().keySet());
    }

    /**
     * Each company's vacancies, in the order of the list (by vacancy code); the companies in the order of their first
     * vacancy here.
     */
    public Map<UUID, List<RunningVacancy>> byCompany() {
        Map<UUID, List<RunningVacancy>> byCompany = new LinkedHashMap<>();
        for (RunningVacancy vacancy : vacancies) {
            byCompany.computeIfAbsent(vacancy.companyId(), id -> new ArrayList<>()).add(vacancy);
        }
        byCompany.replaceAll((companyId, list) -> List.copyOf(list));
        return Collections.unmodifiableMap(byCompany);
    }
}
