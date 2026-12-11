package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.domain.PayrollRate;
import in.anytimework.atwbackend.payroll.domain.PayrollRateRepository;
import in.anytimework.atwbackend.payroll.domain.PayrollRateType;
import in.anytimework.atwbackend.payroll.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;

@Service
@Transactional(readOnly = true)
class PayrollRateLookupServiceImpl implements PayrollRateLookupService {

    private final PayrollRateRepository rates;
    private final PayrollSettingRepository settings;
    private final Clock clock;

    PayrollRateLookupServiceImpl(PayrollRateRepository rates, PayrollSettingRepository settings, Clock clock) {
        this.rates = rates;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public BigDecimal getRateValue(PayrollRateType type, LocalDate asOf) {
        // null asOf means "today", same convention as every other *LookupServiceImpl.resolve() in this
        // codebase - without this, effective_from <= NULL is SQL-UNKNOWN for every row, so the query
        // would silently return zero rows, indistinguishable from "nothing configured".
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        return rates.findFirstByRateTypeAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        type, ActiveStatus.ACTIVE, effectiveAsOf)
                .map(PayrollRate::getRateValue)
                .orElseThrow(() -> new PayrollRateNotConfiguredException(
                        "No active " + type + " payroll rate is configured effective on or before " + effectiveAsOf + "."));
    }

    @Override
    public String getSettingValue(PayrollSettingKey key, LocalDate asOf) {
        LocalDate effectiveAsOf = asOf != null ? asOf : LocalDate.now(clock);
        return settings.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        key, ActiveStatus.ACTIVE, effectiveAsOf)
                .map(PayrollSetting::getSettingValue)
                .orElseThrow(() -> new PayrollRateNotConfiguredException(
                        "No active " + key + " payroll setting is configured effective on or before " + effectiveAsOf + "."));
    }
}
