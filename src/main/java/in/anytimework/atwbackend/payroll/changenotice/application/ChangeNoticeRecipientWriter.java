package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.notification.application.NotificationService;
import in.anytimework.atwbackend.notification.application.SendEmailCommand;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipientRepository;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Tells one company about one payroll change notice, in its own transaction ({@code REQUIRES_NEW}; payroll redesign step
 * 2d): adds the company to the notice's recipients and queues its email in the email outbox
 * ({@link NotificationService#enqueue}) together, so a company is recorded as told exactly when its email is queued. A
 * company already told (a re-run, or two runs at once) gets nothing: the one-per-notice-and-company key adds its row once,
 * and only the run that added it queues the email.
 *
 * <p><b>The withdrawal check.</b> For a CHANGE or REMINDER notice the transaction first locks the change's CHANGE notice
 * row and checks the change has no WITHDRAWN notice; {@link ChangeNoticeService#notifyWithdrawn} takes the same lock
 * before it reads who was told. So a company is either told before the withdrawal reads its recipients (and then gets
 * the withdrawal too), or not told at all.</p>
 *
 * <p><b>The done check.</b> Then the notice the company is told by is read under its lock (the CHANGE notice is that
 * notice already; a REMINDER is locked after it, a WITHDRAWN notice alone): when it is DONE, nothing is added or
 * queued. A run that marks a notice DONE takes the same lock and counts its recipients under it, so a second run of
 * the same notice (the outbox resending its event while the first still runs) never tells a company after the notice
 * was finished, and the count stays right.</p>
 */
@Component
class ChangeNoticeRecipientWriter {

    /** What happened to one company. */
    enum Outcome {
        /** Added to the recipients, and its email queued. */
        QUEUED,
        /** Already a recipient of this notice, or the notice is already DONE: nothing added, nothing queued. */
        ALREADY_TOLD,
        /** The change was withdrawn meanwhile: nothing added, nothing queued (CHANGE and REMINDER notices only). */
        WITHDRAWN
    }

    /**
     * One company to tell.
     *
     * @param companyName  the company's name, kept on the recipient row
     * @param email        the owner's email the notice goes to
     * @param vacancyCount how many of the company's vacancies the change touches
     */
    record Recipient(UUID companyId, String companyName, String email, int vacancyCount) {

        Recipient {
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(email, "email");
        }
    }

    private final PayrollChangeNoticeRepository notices;
    private final PayrollChangeNoticeRecipientRepository recipients;
    private final NotificationService notifications;
    private final EntityManager entityManager;

    ChangeNoticeRecipientWriter(PayrollChangeNoticeRepository notices, PayrollChangeNoticeRecipientRepository recipients,
                                NotificationService notifications, EntityManager entityManager) {
        this.notices = notices;
        this.recipients = recipients;
        this.notifications = notifications;
        this.entityManager = entityManager;
    }

    /**
     * Tells one company, in a new transaction (see the class Javadoc).
     *
     * @param noticeId       the notice the company is told by
     * @param changeNoticeId the change's CHANGE notice, to lock and check for a withdrawal first ({@code noticeId}
     *                       itself for a CHANGE notice); {@code null} for a WITHDRAWN notice
     * @param recipient      the company and the email to tell
     * @param variables      the email template's variables ({@link ChangeNoticeEmail#variables})
     * @return what happened
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Outcome queue(UUID noticeId, UUID changeNoticeId, Recipient recipient, Map<String, Object> variables) {
        Objects.requireNonNull(noticeId, "noticeId");
        Objects.requireNonNull(recipient, "recipient");
        PayrollChangeNotice notice;
        if (changeNoticeId != null) {
            PayrollChangeNotice change = lock(changeNoticeId);
            if (notices.existsBySourceKindAndSourceIdAndNoticeKind(change.getSourceKind(), change.getSourceId(),
                    ChangeNoticeKind.WITHDRAWN)) {
                return Outcome.WITHDRAWN;
            }
            // The lock order: the CHANGE notice, then the notice the company is told by (a REMINDER).
            notice = noticeId.equals(changeNoticeId) ? change : lock(noticeId);
        } else {
            notice = lock(noticeId);
        }
        if (notice.isDone()) {
            return Outcome.ALREADY_TOLD;
        }
        int added = recipients.insertIfAbsent(noticeId, recipient.companyId(), recipient.companyName(),
                recipient.email(), Math.max(0, recipient.vacancyCount()));
        if (added == 0) {
            return Outcome.ALREADY_TOLD;
        }
        notifications.enqueue(new SendEmailCommand(ChangeNoticeEmail.TEMPLATE_CODE, recipient.email(), variables));
        return Outcome.QUEUED;
    }

    /** The notice row, read fresh and locked until the transaction ends. */
    private PayrollChangeNotice lock(UUID noticeId) {
        PayrollChangeNotice notice = entityManager.find(PayrollChangeNotice.class, noticeId,
                LockModeType.PESSIMISTIC_WRITE);
        if (notice == null) {
            throw new IllegalStateException("Payroll change notice " + noticeId + " doesn't exist");
        }
        return notice;
    }
}
