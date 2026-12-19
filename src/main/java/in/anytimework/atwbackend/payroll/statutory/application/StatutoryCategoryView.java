package in.anytimework.atwbackend.payroll.statutory.application;

import java.util.List;
import java.util.UUID;

/**
 * One category tab: the version in force on the asked date ({@code null} if the category only starts later) and
 * every scheduled change after it, oldest first.
 */
public record StatutoryCategoryView(
        UUID id,
        String code,
        String name,
        int displayOrder,
        StatutoryVersionView inForce,
        List<StatutoryVersionView> upcoming
) {
}
