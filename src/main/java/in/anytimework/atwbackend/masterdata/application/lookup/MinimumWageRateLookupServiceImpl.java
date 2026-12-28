package in.anytimework.atwbackend.masterdata.application.lookup;

import in.anytimework.atwbackend.masterdata.domain.MinimumWageRate;
import in.anytimework.atwbackend.masterdata.domain.MinimumWageRateRepository;
import in.anytimework.atwbackend.masterdata.domain.SkillCategory;
import in.anytimework.atwbackend.masterdata.domain.SkillCategoryRepository;
import in.anytimework.atwbackend.masterdata.domain.State;
import in.anytimework.atwbackend.masterdata.domain.StateRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
class MinimumWageRateLookupServiceImpl implements MinimumWageRateLookupService {

    private final MinimumWageRateRepository rates;
    private final StateRepository states;
    private final SkillCategoryRepository skillCategories;
    private final Clock clock;

    MinimumWageRateLookupServiceImpl(MinimumWageRateRepository rates, StateRepository states,
                                     SkillCategoryRepository skillCategories, Clock clock) {
        this.rates = rates;
        this.states = states;
        this.skillCategories = skillCategories;
        this.clock = clock;
    }

    @Override
    public Optional<MinimumWageRateSummary> resolve(UUID stateId, UUID skillCategoryId, LocalDate asOf) {
        // null asOf means "today", same convention as MinimumWageRateService.resolveEffective() -
        // without this, effective_from <= NULL is SQL-UNKNOWN for every row, so the query would
        // silently return zero rows, indistinguishable from "no rate configured at all".
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        return rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        stateId, skillCategoryId, ActiveStatus.ACTIVE, effectiveAsOf)
                .map(r -> new MinimumWageRateSummary(r.getId(), r.getMinDailyRate(), r.getEffectiveFrom()));
    }

    @Override
    public Optional<MinimumWageRateDetails> details(UUID rateId) {
        return rates.findById(rateId).map(rate -> new MinimumWageRateDetails(rate.getId(), rate.getStateId(),
                states.findById(rate.getStateId()).map(State::getName).orElse(null), rate.getSkillCategoryId(),
                skillCategories.findById(rate.getSkillCategoryId()).map(SkillCategory::getName).orElse(null),
                rate.getMinDailyRate(), rate.getEffectiveFrom(), rate.getStatus() == ActiveStatus.ACTIVE,
                rate.isLateNotice(), rate.getReason(), rate.getReplacesRateId(), rateBefore(rate)));
    }

    @Override
    public List<UUID> rateIdsOf(UUID stateId, UUID skillCategoryId) {
        return rates.findIdsOfPair(stateId, skillCategoryId);
    }

    @Override
    public Optional<LocalDate> nextActiveFrom(UUID stateId, UUID skillCategoryId, LocalDate after) {
        return rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                        stateId, skillCategoryId, ActiveStatus.ACTIVE, after)
                .map(MinimumWageRate::getEffectiveFrom);
    }

    /**
     * The rate {@code rate} changed from: the replaced row's rate for a late notice that replaced one, else the ACTIVE
     * rate in force the day before its date (never {@code rate} itself, which starts on its date); {@code null} when
     * none was in force.
     */
    private BigDecimal rateBefore(MinimumWageRate rate) {
        Optional<MinimumWageRate> before = rate.getReplacesRateId() != null
                ? rates.findById(rate.getReplacesRateId())
                : rates.findFirstByStateIdAndSkillCategoryIdAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        rate.getStateId(), rate.getSkillCategoryId(), ActiveStatus.ACTIVE, rate.getEffectiveFrom().minusDays(1));
        return before.map(MinimumWageRate::getMinDailyRate).orElse(null);
    }
}
