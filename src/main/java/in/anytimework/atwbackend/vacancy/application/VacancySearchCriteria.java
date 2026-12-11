package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

import java.util.Set;
import java.util.UUID;

/**
 * Each field is an optional filter - null or empty means "don't filter on this", mirroring
 * {@code company.application.CompanySearchCriteria}'s exact contract. Every multi-valued field matches
 * ANY of the given values for that field (an OR within the field), and every non-empty field is ANDed
 * together. {@code companyId} is single-valued, not a set - a deliberate exception, same shape as the
 * underlying single-valued tenant-scope predicate it feeds (e.g. a future company-portal listing of
 * only its own postings), unlike every other filter here. {@code search} matches {@code vacancyCode}
 * (case-insensitive, substring).
 */
public record VacancySearchCriteria(
        Set<VacancyStatus> statuses,
        Set<VacancyType> vacancyTypes,
        UUID companyId,
        Set<UUID> designationIds,
        String search
) {
}
