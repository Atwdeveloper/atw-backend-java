package in.anytimework.atwbackend.payroll.application.lookup;

import in.anytimework.atwbackend.payroll.statutory.domain.LegacyStatutoryRateRow;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryVersionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;

/** The thin statutory adapter (plan §13): see {@link PayrollRateLookupService}. Deleted in step 1f. */
@Service
@Transactional(readOnly = true)
class PayrollRateLookupServiceImpl implements PayrollRateLookupService {

    private final StatutoryCategoryVersionRepository versions;
    private final Clock clock;

    PayrollRateLookupServiceImpl(StatutoryCategoryVersionRepository versions, Clock clock) {
        this.versions = versions;
        this.clock = clock;
    }

    @Override
    public BigDecimal getRateValue(LegacyStatutoryRate rate, LocalDate asOf) {
        // null asOf means "today": effective_from <= NULL would match nothing, indistinguishable from "not set up".
        LocalDate date = asOf != null ? asOf : LocalDate.now(clock);
        LegacyStatutoryRateRow row = versions.findLegacyRate(rate.categoryCode(), rate.displayOrder(), date)
                .orElseThrow(() -> new PayrollRateNotConfiguredException("No " + rate.categoryCode()
                        + " statutory version is in force on " + date + " (needed for " + rate + ")."));
        if (row.getComponentId() == null) {
            throw new PayrollRateNotConfiguredException("The " + rate.categoryCode() + " category has no row number "
                    + rate.displayOrder() + " (needed for " + rate + ").");
        }
        if (rate.wageCeiling()) {
            if (row.getWageCeiling() == null) {
                throw new PayrollRateNotConfiguredException("The " + rate.categoryCode() + " row number "
                        + rate.displayOrder() + " has no wage ceiling on " + date + " (needed for " + rate + ").");
            }
            return row.getWageCeiling();
        }
        boolean on = Boolean.TRUE.equals(row.getCategoryActive()) && Boolean.TRUE.equals(row.getRowActive());
        return on ? row.getRatePercent() : BigDecimal.ZERO;
    }
}
