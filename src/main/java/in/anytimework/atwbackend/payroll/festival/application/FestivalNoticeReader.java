package in.anytimework.atwbackend.payroll.festival.application;

import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestival;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalChangeRepository;
import in.anytimework.atwbackend.payroll.festival.domain.PayrollFestivalRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * What a festival's change notice says (payroll redesign step 2f, plan §18 AY-11): read by the change notices
 * ({@code ChangeFactsReader}) for {@code ChangeSourceKind.FESTIVAL}, whose source id is a {@code payroll_festival_change}
 * row.
 */
@Component
public class FestivalNoticeReader {

    private final PayrollFestivalChangeRepository changes;
    private final PayrollFestivalRepository festivals;

    public FestivalNoticeReader(PayrollFestivalChangeRepository changes, PayrollFestivalRepository festivals) {
        this.changes = changes;
        this.festivals = festivals;
    }

    /**
     * One change's notice facts; empty when the change row (or its festival) doesn't exist.
     *
     * @param changeId a {@code payroll_festival_change} row
     */
    @Transactional(readOnly = true)
    public Optional<FestivalNoticeFacts> facts(UUID changeId) {
        return changes.findById(Objects.requireNonNull(changeId, "changeId"))
                .flatMap(change -> festivals.findById(change.getFestivalId())
                        .map(festival -> new FestivalNoticeFacts(festival.getCompanyId(), change.getTitle(),
                                change.getFestivalDate(), change.lineList(), festival.details())));
    }

    /**
     * A festival change as its notice tells it.
     *
     * @param date  the date the change is about (the festival's date after a change)
     * @param shape the festival's scope now, which decides the vacancies listed (a deleted festival keeps its scope)
     */
    public record FestivalNoticeFacts(UUID companyId, String title, LocalDate date, List<String> lines,
                                      PayrollFestival.Details shape) {
    }
}
