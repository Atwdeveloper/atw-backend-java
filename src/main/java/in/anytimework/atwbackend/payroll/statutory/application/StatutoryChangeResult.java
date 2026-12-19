package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;
import java.util.UUID;

/** The result of a statutory write (new category, change from a date, cancel): the version plus any warnings. */
public record StatutoryChangeResult(
        UUID categoryId,
        String categoryCode,
        String categoryName,
        StatutoryVersionView version,
        List<String> warnings
) {
}
