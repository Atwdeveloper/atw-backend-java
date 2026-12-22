package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

/** One vacancy type's fixed rules; see {@code VacancyTypeRule}. */
public record VacancyTypeRuleView(VacancyType vacancyType, PayoutFrequency payoutFrequency) {
}
