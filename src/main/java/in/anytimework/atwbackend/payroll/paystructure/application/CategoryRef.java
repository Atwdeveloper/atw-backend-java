package in.anytimework.atwbackend.payroll.paystructure.application;

import java.util.Objects;
import java.util.UUID;

/**
 * A statutory category as the Pay Structure rules see it (design §6.2), built by the loader from
 * {@code StatutoryService.listCategories(date)}. The rules never call the statutory module themselves.
 *
 * @param name                  the law's name, printed in messages (e.g. {@code ESIC})
 * @param activeInLaw           the category is active in law on the date the check is about (today for Save, the
 *                              effective date for Activate): {@code inForce != null && inForce.categoryActive()}
 * @param activeNowOrScheduled  active in law today, or a scheduled law version makes it active later. D9's Save rule
 *                              needs this: a category whose first version starts in the future can be switched on
 *                              to prepare a draft, but one that is inactive with nothing scheduled can't.
 */
public record CategoryRef(UUID id, String code, String name, int displayOrder, boolean activeInLaw,
                          boolean activeNowOrScheduled) {

    public CategoryRef {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
    }
}
