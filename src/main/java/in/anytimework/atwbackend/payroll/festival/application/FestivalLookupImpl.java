package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestival;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * {@link FestivalLookup}: the active festivals of a company that cover one vacancy (payroll redesign step 2f). One
 * indexed query for the company's festivals between the dates, their sites and vacancies in batches; the scope is
 * matched here.
 */
@Service
@Transactional(readOnly = true)
public class FestivalLookupImpl implements FestivalLookup {

    private static final Logger log = LoggerFactory.getLogger(FestivalLookupImpl.class);

    private final PayrollFestivalRepository festivals;

    public FestivalLookupImpl(PayrollFestivalRepository festivals) {
        this.festivals = festivals;
    }

    @Override
    public Map<LocalDate, FestivalDay> festivals(UUID companyId, UUID vacancyId, UUID companyAddressId, LocalDate from,
                                                 LocalDate to) {
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (from.isAfter(to)) {
            return Map.of();
        }
        Map<LocalDate, FestivalDay> byDate = new LinkedHashMap<>();
        for (PayrollFestival festival : festivals.findActiveBetween(companyId, from, to)) {
            if (!festival.covers(vacancyId, companyAddressId)) {
                continue;
            }
            FestivalDay first = byDate.putIfAbsent(festival.getFestivalDate(), toDay(festival));
            if (first != null) {
                // The festival screens refuse a second festival on a vacancy's date; the first added counts.
                log.error("Vacancy {} is covered by two active festivals on {}: {} counts, {} is ignored", vacancyId,
                        festival.getFestivalDate(), first.festivalId(), festival.getId());
            }
        }
        return Collections.unmodifiableMap(byDate);
    }

    @Override
    public Optional<FestivalDay> festival(UUID festivalId) {
        return festivals.findById(Objects.requireNonNull(festivalId, "festivalId"))
                .filter(PayrollFestival::isActive)
                .map(FestivalLookupImpl::toDay);
    }

    static FestivalDay toDay(PayrollFestival festival) {
        return new FestivalDay(festival.getId(), festival.getCompanyId(), festival.getFestivalDate(),
                festival.getName(), festival.getMultiplier());
    }
}
