package in.anytimework.atwbackend.payroll.changenotice.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One payroll change notice with the companies it told (payroll redesign step 2d).
 *
 * @param notice     the notice, as the list shows it
 * @param recipients the companies told, by company name
 */
public record ChangeNoticeDetailView(ChangeNoticeView notice, List<RecipientView> recipients) {

    public ChangeNoticeDetailView {
        recipients = List.copyOf(recipients);
    }

    /**
     * One company told.
     *
     * @param companyName  the company's name when it was told
     * @param email        the owner's email the notice went to, as it was then
     * @param vacancyCount how many of the company's running vacancies the change touched
     * @param queuedAt     when the email was queued in the outbox
     */
    public record RecipientView(UUID companyId, String companyName, String email, int vacancyCount, Instant queuedAt) {
    }
}
