package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.FestivalLookup;
import in.anytimework.atwbackend.vacancy.domain.Vacancy;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

/**
 * A vacancy's working days: every day that is neither one of its week-offs nor one of the company's festivals covering
 * it (2 Jan 2027 hardening, plan §18 BC-8). Attendance already treats a festival as a day off like a week-off (AY-5,
 * AY-7); the vacancy checks use the same days through this class: the first removed day of a cancel or shorten, the
 * working day a newly assigned worker must still have, and whether a trial fits.
 *
 * <p>Payroll owns the festival calendar ({@link FestivalLookup}); festivals are entered for tomorrow or later, so a
 * check made today only sees the festivals known today. A vacancy with no id yet (an unsaved draft) has no festival.</p>
 */
@Component
public class VacancyWorkingDays {

    private final FestivalLookup festivals;

    public VacancyWorkingDays(FestivalLookup festivals) {
        this.festivals = festivals;
    }

    /** The first working day from {@code from} to {@code to} (both included); {@code null} if there is none. */
    LocalDate firstWorkingDay(Vacancy vacancy, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return null;
        }
        Set<DayOfWeek> weekOffs = VacancyService.toWeekOffDaySet(vacancy.getWeekOffDays());
        Set<LocalDate> festivalDays = festivalDays(vacancy, from, to);
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!weekOffs.contains(day.getDayOfWeek()) && !festivalDays.contains(day)) {
                return day;
            }
        }
        return null;
    }

    /**
     * How many working days there are from {@code from} to {@code to} (both included), counting no further than
     * {@code enough}: a check that only needs to know "at least N" stops there.
     */
    long countWorkingDays(Vacancy vacancy, LocalDate from, LocalDate to, long enough) {
        Set<DayOfWeek> weekOffs = VacancyService.toWeekOffDaySet(vacancy.getWeekOffDays());
        if (weekOffs.size() == DayOfWeek.values().length || from.isAfter(to)) {
            return 0;
        }
        Set<LocalDate> festivalDays = festivalDays(vacancy, from, to);
        long count = 0;
        for (LocalDate day = from; !day.isAfter(to) && count < enough; day = day.plusDays(1)) {
            if (!weekOffs.contains(day.getDayOfWeek()) && !festivalDays.contains(day)) {
                count++;
            }
        }
        return count;
    }

    private Set<LocalDate> festivalDays(Vacancy vacancy, LocalDate from, LocalDate to) {
        if (vacancy.getId() == null) {
            return Set.of();
        }
        return festivals.festivals(vacancy.getCompanyId(), vacancy.getId(), vacancy.getCompanyAddressId(), from, to)
                .keySet();
    }
}
