package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldKey;

/**
 * Input to {@code VacancyTypeFieldConfigService.upsert}: the (vacancyType, fieldKey) pair to update and
 * its new {@code visible}/{@code defaultValue}. Named "upsert" to match this module's own business-rule
 * vocabulary, but every pair always has exactly one row, seeded by {@code V45__vacancy.sql} - in
 * practice this is always an update of an existing row (see
 * {@link in.anytimework.atwbackend.vacancy.domain.VacancyTypeFieldConfig#update}), never a true insert;
 * {@code VacancyTypeFieldConfigService.upsert} throws {@code ResourceNotFoundException} in the
 * should-never-happen case the pair is somehow missing, rather than silently inserting a 29th row.
 */
public record VacancyTypeFieldConfigUpsertCommand(
        VacancyType vacancyType,
        VacancyTypeFieldKey fieldKey,
        boolean visible,
        String defaultValue
) {
}
