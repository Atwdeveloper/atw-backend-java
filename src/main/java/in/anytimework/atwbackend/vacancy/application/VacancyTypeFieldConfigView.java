package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;

import java.util.UUID;

/**
 * One (vacancyType, fieldKey) row's current frontend-visibility configuration - returned by
 * {@code VacancyTypeFieldConfigService.list}/{@code upsert}. Mirrors
 * {@link in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldConfig} field-for-field; see that
 * entity's class Javadoc for the full (vacancyType x fieldKey) contract (always exactly 28 rows, no
 * delete, upsert is always an in-place update).
 */
public record VacancyTypeFieldConfigView(
        UUID id,
        VacancyType vacancyType,
        VacancyTypeFieldKey fieldKey,
        boolean visible,
        String defaultValue
) {
}
