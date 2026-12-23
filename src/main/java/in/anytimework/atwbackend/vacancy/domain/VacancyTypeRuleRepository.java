package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/** Reads only: {@link VacancyTypeRule} is changed by migrations, never by the application. */
public interface VacancyTypeRuleRepository extends Repository<VacancyTypeRule, VacancyType> {

    List<VacancyTypeRule> findAll();

    Optional<VacancyTypeRule> findById(VacancyType vacancyType);
}
