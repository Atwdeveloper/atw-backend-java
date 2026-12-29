package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.festival.domain.FestivalScope;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * A festival as the admin sends it (add or change; payroll redesign step 2f). Checked by {@link FestivalService}: any
 * field may be {@code null} or wrong here.
 *
 * @param companyId  the company; a change can't move a festival to another company
 * @param siteIds    a SITE festival's company addresses
 * @param vacancyIds a VACANCY festival's vacancies
 */
public record FestivalCommand(UUID companyId, LocalDate date, String name, BigDecimal multiplier, FestivalScope scope,
                              List<UUID> siteIds, List<UUID> vacancyIds) {

    public FestivalCommand {
        siteIds = siteIds == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(siteIds));
        vacancyIds = vacancyIds == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(vacancyIds));
    }
}
