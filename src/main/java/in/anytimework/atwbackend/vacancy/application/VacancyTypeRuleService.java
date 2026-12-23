package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeRule;
import in.anytimework.atwbackend.vacancy.domain.VacancyTypeRuleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * The fixed per-type vacancy rules (plan §18 AJ-2): the list for the admin API and the payout frequency
 * {@link VacancyService} copies into a vacancy when it is saved. Four rows, read from the database each time (no cache:
 * one primary-key read per vacancy save).
 */
@Service
public class VacancyTypeRuleService {

    private final VacancyTypeRuleRepository rules;

    public VacancyTypeRuleService(VacancyTypeRuleRepository rules) {
        this.rules = rules;
    }

    /** Every type's rules, in {@link VacancyType} order (Salary, Daily, Hourly, Piece Rate). */
    @Transactional(readOnly = true)
    public List<VacancyTypeRuleView> list() {
        return rules.findAll().stream()
                .sorted(Comparator.comparing(VacancyTypeRule::getVacancyType))
                .map(r -> new VacancyTypeRuleView(r.getVacancyType(), r.getPayoutFrequency()))
                .toList();
    }

    /**
     * The payout frequency every vacancy of {@code type} gets. A missing row is a broken migration, not a user error,
     * so it fails loudly (500) instead of saving a vacancy without one.
     */
    @Transactional(readOnly = true)
    public PayoutFrequency payoutFrequency(VacancyType type) {
        Objects.requireNonNull(type, "type");
        return rules.findById(type).map(VacancyTypeRule::getPayoutFrequency)
                .orElseThrow(() -> new IllegalStateException("No vacancy_type_rule row for " + type));
    }
}
