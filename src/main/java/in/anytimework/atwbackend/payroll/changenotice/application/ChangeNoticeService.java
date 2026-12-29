package in.anytimework.atwbackend.payroll.changenotice.application;

import in.anytimework.atwbackend.company.application.lookup.CompanyLookupService;
import in.anytimework.atwbackend.company.application.lookup.CompanyNoticeContact;
import in.anytimework.atwbackend.payroll.application.lookup.RunningVacancyLookup.RunningVacancy;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeFactsReader.ChangeFacts;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeRecipientWriter.Outcome;
import in.anytimework.atwbackend.payroll.changenotice.application.ChangeNoticeRecipientWriter.Recipient;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeNoticeStatus;
import in.anytimework.atwbackend.payroll.changenotice.domain.ChangeSourceKind;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNotice;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipient;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRecipientRepository;
import in.anytimework.atwbackend.payroll.changenotice.domain.PayrollChangeNoticeRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.ObjIntConsumer;

/**
 * Emails the owners of the companies a payroll change affects, and records who was told (payroll redesign step 2d;
 * owner decisions of 26 Dec 2026): a statutory change, a Payroll Settings change that reaches running vacancies, or a
 * minimum wage change. A failed email never undoes the change: every notice is sent after the change's own transaction
 * committed.
 *
 * <ul>
 *   <li>{@link #notifyChange}: when the change is saved (through {@link ChangeNoticeListener}, right after the save
 *       commits): one CHANGE notice, and one email to the owner of each affected company. A late government notice is
 *       told the same way, with its own wording.</li>
 *   <li>{@link #notifyWithdrawn}: when a change is cancelled before its date: one WITHDRAWN notice to the companies
 *       that were told about it, at the email they were told at (nothing is worked out again).</li>
 *   <li>{@link #sendDueReminders}: every morning ({@link ChangeNoticeReminderTimer}): one REMINDER notice, a few days
 *       before a change starts, to the companies it affects then (worked out again). Never for a late government notice
 *       (its date has passed), nor for a change saved inside the reminder window (it was just announced), nor after a
 *       withdrawal.</li>
 * </ul>
 *
 * <p><b>A reminder left unfinished</b> (a run that failed for a company keeps it PENDING, and the next day's run
 * finishes it) is closed, DONE with the companies it had told, once no run can finish it: by the withdrawal of its
 * change ({@link #CLOSED_WITHDRAWN}), or by the first run on or after the day its change starts
 * ({@link #CLOSED_STARTED}).</p>
 *
 * <p><b>Each company in its own transaction.</b> The notice row is added once ({@code INSERT … ON CONFLICT DO NOTHING});
 * each company's recipient row and queued email are written together by {@link ChangeNoticeRecipientWriter}, so a
 * re-run (the outbox retrying a failed run, or two runs at once) skips the companies already told and emails nobody
 * twice. A company that fails is counted and the others still go out; the notice then stays PENDING and the call
 * throws, so the listener's publication fails and the outbox retries it. When every company was handled the notice is
 * DONE, written under the notice row's lock (a done notice never changes again).</p>
 *
 * <p>The affected companies are those with a running vacancy the change touches ({@link ChangeImpactService}); one is
 * told only when it is ACTIVE with an ACTIVE owner login ({@link CompanyLookupService#noticeContacts}), the others are
 * counted in the summary. No transaction of its own: the reads, the notice row and each company use short transactions
 * of their own, so a long list holds no connection or lock.</p>
 *
 * <p>Nothing calls it while {@code atw.payroll.change-notices.enabled} is false: the listener and the reminder timer
 * aren't started then.</p>
 */
@Service
public class ChangeNoticeService {

    /** The summary of a call whose changed row no longer exists (nothing is written). */
    static final String SOURCE_GONE = "The change no longer exists: no notice was sent.";

    /** The summary of a call about a change companies aren't told about (nothing is written). */
    static final String NOT_TOLD = "Companies aren't told about this change: no notice was sent.";

    /** The summary of a CHANGE notice whose change was cancelled before it went out. */
    static final String CANCELLED_BEFORE_SENT = "The change was cancelled before its notice went out.";

    /** The summary of a WITHDRAWN notice when no company had been told about the change. */
    static final String NOBODY_TOLD = "No company had been told.";

    /** The summary of a CHANGE or REMINDER notice when no running vacancy is affected. */
    static final String NO_COMPANY_AFFECTED = "No running vacancy is affected: no company to tell.";

    /** The summary of a REMINDER notice left unfinished, closed by its change's withdrawal. */
    static final String CLOSED_WITHDRAWN = "Closed: the change was withdrawn before the reminder finished.";

    /** The summary of a REMINDER notice left unfinished, closed by the first run on or after its change's date. */
    static final String CLOSED_STARTED = "Closed: the change started before the reminder finished.";

    private static final Logger log = LoggerFactory.getLogger(ChangeNoticeService.class);

    /** The order companies are told in: by name, then id. */
    private static final Comparator<Target> BY_COMPANY_NAME = Comparator
            .comparing((Target t) -> t.recipient().companyName(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(t -> t.recipient().companyId());

    private final ChangeFactsReader factsReader;
    private final CompanyLookupService companies;
    private final ChangeNoticeRecipientWriter writer;
    private final PayrollChangeNoticeRepository notices;
    private final PayrollChangeNoticeRecipientRepository recipients;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final int reminderDaysBefore;

    ChangeNoticeService(ChangeFactsReader factsReader, CompanyLookupService companies,
                        ChangeNoticeRecipientWriter writer, PayrollChangeNoticeRepository notices,
                        PayrollChangeNoticeRecipientRepository recipients, EntityManager entityManager,
                        PlatformTransactionManager transactionManager, Clock clock,
                        @Value("${atw.payroll.change-notices.reminder-days-before:3}") int reminderDaysBefore) {
        this.factsReader = factsReader;
        this.companies = companies;
        this.writer = writer;
        this.notices = notices;
        this.recipients = recipients;
        this.entityManager = entityManager;
        this.transactions = new TransactionTemplate(transactionManager);
        this.clock = clock;
        if (reminderDaysBefore < 1) {
            throw new IllegalArgumentException("atw.payroll.change-notices.reminder-days-before must be at least 1, not "
                    + reminderDaysBefore);
        }
        this.reminderDaysBefore = reminderDaysBefore;
    }

    /**
     * The CHANGE notice of a saved change: emails the owner of each affected company once. Safe to call any number of
     * times and at the same moment as another call: a done notice is never sent again, a company never twice.
     *
     * @param sourceKind what was saved
     * @param sourceId   the saved row
     * @return what the call did, in one line (the notice's summary)
     * @throws RuntimeException when a company couldn't be told (the notice stays PENDING; a re-run tells the rest), or
     *                          the facts or contacts couldn't be read
     */
    public String notifyChange(ChangeSourceKind sourceKind, UUID sourceId) {
        Optional<ChangeFacts> found = factsReader.read(Objects.requireNonNull(sourceKind, "sourceKind"),
                Objects.requireNonNull(sourceId, "sourceId"));
        String skipped = skipReason(sourceKind, sourceId, found);
        if (skipped != null) {
            return skipped;
        }
        ChangeFacts facts = found.get();
        PayrollChangeNotice notice = open(facts, ChangeNoticeKind.CHANGE);
        if (notice.isDone()) {
            return notice.getLastSummary();
        }
        if (!facts.live()) {
            return finish(notice.getId(), (row, told) -> row.markDone(clock.instant(), told, told == 0
                    ? CANCELLED_BEFORE_SENT
                    : "The change was cancelled while its notice was going out; " + companies(told) + " had been told."));
        }
        return deliverToAffected(notice.getId(), notice.getId(), ChangeNoticeKind.CHANGE, facts).summary();
    }

    /**
     * The WITHDRAWN notice of a change cancelled before its date: emails every company told about it (its CHANGE notice's
     * recipients, then its REMINDER's not among them), at the email it was told at. When none was told, the notice is
     * DONE with 0. A REMINDER still PENDING (a run that failed) is closed ({@link #CLOSED_WITHDRAWN}): it would never
     * finish now. Safe to call any number of times, like {@link #notifyChange}.
     *
     * @param sourceKind what was cancelled
     * @param sourceId   the cancelled row
     * @return what the call did, in one line
     * @throws RuntimeException when a company couldn't be told (the notice stays PENDING; a re-run tells the rest)
     */
    public String notifyWithdrawn(ChangeSourceKind sourceKind, UUID sourceId) {
        Optional<ChangeFacts> found = factsReader.read(Objects.requireNonNull(sourceKind, "sourceKind"),
                Objects.requireNonNull(sourceId, "sourceId"));
        String skipped = skipReason(sourceKind, sourceId, found);
        if (skipped != null) {
            return skipped;
        }
        ChangeFacts facts = found.get();
        PayrollChangeNotice notice = open(facts, ChangeNoticeKind.WITHDRAWN);
        if (notice.isDone()) {
            return notice.getLastSummary();
        }
        List<PayrollChangeNoticeRecipient> told = companiesTold(sourceKind, sourceId);
        if (told.isEmpty()) {
            return finish(notice.getId(), (row, count) -> row.markDone(clock.instant(), count, NOBODY_TOLD));
        }
        Map<UUID, CompanyNoticeContact> contacts = companies.noticeContacts(
                told.stream().map(PayrollChangeNoticeRecipient::getCompanyId).toList());
        List<Target> targets = new ArrayList<>(told.size());
        for (PayrollChangeNoticeRecipient was : told) {
            CompanyNoticeContact contact = contacts.get(was.getCompanyId());
            // Greet by name only when the owner told then is still the owner (same email); else "Hello,".
            String ownerName = contact != null && contact.ownerEmail() != null
                    && contact.ownerEmail().equalsIgnoreCase(was.getEmail()) ? contact.ownerName() : null;
            targets.add(new Target(new Recipient(was.getCompanyId(), was.getCompanyName(), was.getEmail(),
                    was.getVacancyCount()), ownerName, List.of()));
        }
        return deliver(notice.getId(), null, ChangeNoticeKind.WITHDRAWN, facts, targets, told.size(), 0).summary();
    }

    /**
     * The reminders due on {@code today} (the class Javadoc says which): one REMINDER notice per change, to the
     * companies it affects now. A change that fails is counted and the others still go; its reminder stays PENDING and
     * is tried again by the next day's run while the change is still ahead. First, the reminders left PENDING whose
     * change has started by {@code today} are closed ({@link #CLOSED_STARTED}): no run would finish them.
     *
     * @param today the day the job runs (India)
     * @return what the run did, in one line, for the job's log
     */
    public String sendDueReminders(LocalDate today) {
        Objects.requireNonNull(today, "today");
        int closed = closeUnfinishedReminders(today);
        List<UUID> due = notices.findIdsDueReminder(today, today.plusDays(reminderDaysBefore), reminderDaysBefore);
        int reminded = 0;
        int emails = 0;
        int skipped = 0;
        int failed = 0;
        for (UUID changeNoticeId : due) {
            try {
                OptionalInt queued = remind(changeNoticeId);
                if (queued.isPresent()) {
                    reminded++;
                    emails += queued.getAsInt();
                } else {
                    skipped++;
                }
            } catch (RuntimeException e) {
                failed++;
                log.warn("Couldn't send the reminder of payroll change notice {}", changeNoticeId, e);
            }
        }
        return due.size() + " change(s) due a reminder: " + reminded + " reminded (" + emails + " email(s) queued), "
                + skipped + " skipped, " + failed + " failed; " + closed + " unfinished reminder(s) closed because "
                + "their change has started";
    }

    // ================================================================================================== steps

    /**
     * Why no notice is sent about a change (logged at INFO), or {@code null} when one is: its row no longer exists (e.g.
     * deleted), or companies aren't told about it. Nothing is written then, and nothing is thrown (a throw would only
     * make the outbox retry an event that can never send anything).
     */
    private static String skipReason(ChangeSourceKind sourceKind, UUID sourceId, Optional<ChangeFacts> found) {
        if (found.isEmpty()) {
            log.info("No payroll change notice for {} {}: the changed row no longer exists", sourceKind, sourceId);
            return SOURCE_GONE;
        }
        if (!found.get().notifiesCompanies()) {
            log.info("No payroll change notice for {} {}: companies aren't told about this change", sourceKind, sourceId);
            return NOT_TOLD;
        }
        return null;
    }

    /** One reminder; the emails queued, or empty when skipped (the change is gone, no longer stands, or was reminded). */
    private OptionalInt remind(UUID changeNoticeId) {
        Optional<PayrollChangeNotice> change = notices.findById(changeNoticeId);
        if (change.isEmpty()) {
            return OptionalInt.empty();
        }
        ChangeSourceKind sourceKind = change.get().getSourceKind();
        UUID sourceId = change.get().getSourceId();
        Optional<ChangeFacts> found = factsReader.read(sourceKind, sourceId);
        if (skipReason(sourceKind, sourceId, found) != null) {
            return OptionalInt.empty();
        }
        if (!found.get().live()) {
            log.info("No reminder for {} {}: the change was cancelled", sourceKind, sourceId);
            return OptionalInt.empty();
        }
        PayrollChangeNotice reminder = open(found.get(), ChangeNoticeKind.REMINDER);
        if (reminder.isDone()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(deliverToAffected(reminder.getId(), changeNoticeId, ChangeNoticeKind.REMINDER,
                found.get()).queued());
    }

    /** Adds the change's notice of this kind unless it exists (a REMINDER is never late), and reads it. */
    private PayrollChangeNotice open(ChangeFacts facts, ChangeNoticeKind kind) {
        boolean late = kind != ChangeNoticeKind.REMINDER && facts.lateNotice();
        String title = PayrollChangeNotice.fitTitle(facts.title());
        return transactions.execute(tx -> {
            notices.insertIfAbsent(facts.kind().name(), facts.sourceId(), kind.name(), facts.effectiveFrom(), late,
                    title);
            return notices.findBySourceKindAndSourceIdAndNoticeKind(facts.kind(), facts.sourceId(), kind)
                    .orElseThrow(() -> new IllegalStateException("The " + kind + " notice of " + facts.kind() + " "
                            + facts.sourceId() + " wasn't added"));
        });
    }

    /**
     * The companies told about a change: its CHANGE notice's recipients, then its REMINDER's not among them, by company.
     * Read under the CHANGE notice's lock, which each company's transaction of a CHANGE or REMINDER notice also takes
     * ({@link ChangeNoticeRecipientWriter}): a company told before this read is in it, and one not yet told sees the
     * WITHDRAWN notice (added before this read) and is never told. A REMINDER still PENDING is closed here, under the
     * same lock: DONE with {@link #CLOSED_WITHDRAWN} and the companies it had told. Locks the CHANGE notice, then the
     * REMINDER: the order every transaction takes them in.
     */
    private List<PayrollChangeNoticeRecipient> companiesTold(ChangeSourceKind sourceKind, UUID sourceId) {
        return transactions.execute(tx -> {
            Optional<PayrollChangeNotice> change = notices.lockBySourceKindAndSourceIdAndNoticeKind(sourceKind, sourceId,
                    ChangeNoticeKind.CHANGE);
            if (change.isEmpty()) {
                return List.of();
            }
            Optional<PayrollChangeNotice> reminder = notices.lockBySourceKindAndSourceIdAndNoticeKind(sourceKind,
                    sourceId, ChangeNoticeKind.REMINDER);
            Map<UUID, PayrollChangeNoticeRecipient> told = new LinkedHashMap<>();
            recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(change.get().getId())
                    .forEach(r -> told.putIfAbsent(r.getCompanyId(), r));
            reminder.ifPresent(row -> {
                List<PayrollChangeNoticeRecipient> reminded =
                        recipients.findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(row.getId());
                reminded.forEach(r -> told.putIfAbsent(r.getCompanyId(), r));
                if (!row.isDone()) {
                    row.markDone(clock.instant(), reminded.size(), CLOSED_WITHDRAWN);
                }
            });
            return List.copyOf(told.values());
        });
    }

    /**
     * Closes the REMINDER notices a failed run left PENDING whose change has started by {@code today}: a reminder goes
     * out only before its change starts, so no run would finish them. Each becomes DONE with {@link #CLOSED_STARTED}
     * and the companies it had told; one that can't be closed now is logged and closed by a later run.
     *
     * @return how many were closed
     */
    private int closeUnfinishedReminders(LocalDate today) {
        Specification<PayrollChangeNotice> unfinishedAndStarted = (root, query, cb) -> cb.and(
                cb.equal(root.get("noticeKind"), ChangeNoticeKind.REMINDER),
                cb.equal(root.get("status"), ChangeNoticeStatus.PENDING),
                cb.lessThanOrEqualTo(root.get("effectiveFrom"), today));
        int closed = 0;
        for (PayrollChangeNotice reminder : notices.findAll(unfinishedAndStarted)) {
            try {
                if (closeReminder(reminder.getId(), CLOSED_STARTED)) {
                    closed++;
                }
            } catch (RuntimeException e) {
                log.warn("Couldn't close the unfinished reminder notice {}", reminder.getId(), e);
            }
        }
        return closed;
    }

    /**
     * Closes one unfinished REMINDER notice under its row's lock: DONE with {@code summary} and its recipient count.
     * False when it was done meanwhile, or no longer exists.
     */
    private boolean closeReminder(UUID reminderId, String summary) {
        return Boolean.TRUE.equals(transactions.execute(tx -> {
            PayrollChangeNotice row = entityManager.find(PayrollChangeNotice.class, reminderId,
                    LockModeType.PESSIMISTIC_WRITE);
            if (row == null || row.isDone()) {
                return false;
            }
            row.markDone(clock.instant(), (int) recipients.countByNoticeId(reminderId), summary);
            return true;
        }));
    }

    /** Tells the companies with a running vacancy the change touches; those without an active owner are counted. */
    private Delivery deliverToAffected(UUID noticeId, UUID changeNoticeId, ChangeNoticeKind kind, ChangeFacts facts) {
        Map<UUID, List<String>> codesByCompany = vacancyCodesByCompany(facts.affected());
        if (facts.ownCompanyId() != null) {
            // A company's own change (a festival, step 2f): that company is told, even with no vacancy affected, and
            // no other company is.
            List<String> own = codesByCompany.getOrDefault(facts.ownCompanyId(), new ArrayList<>());
            codesByCompany = new LinkedHashMap<>();
            codesByCompany.put(facts.ownCompanyId(), own);
        }
        Map<UUID, CompanyNoticeContact> contacts = codesByCompany.isEmpty() ? Map.of()
                : companies.noticeContacts(codesByCompany.keySet());
        List<Target> targets = new ArrayList<>(contacts.size());
        int noOwner = 0;
        for (Map.Entry<UUID, List<String>> company : codesByCompany.entrySet()) {
            CompanyNoticeContact contact = contacts.get(company.getKey());
            if (contact == null || contact.ownerEmail() == null || contact.ownerEmail().isBlank()) {
                noOwner++;
                continue;
            }
            List<String> codes = company.getValue();
            targets.add(new Target(new Recipient(company.getKey(), contact.companyName(), contact.ownerEmail(),
                    codes.size()), contact.ownerName(), codes));
        }
        return deliver(noticeId, changeNoticeId, kind, facts, targets, codesByCompany.size(), noOwner);
    }

    /**
     * Tells each company, by name, each in its own transaction, then writes the notice's state: DONE when no company
     * failed (or the change was withdrawn meanwhile: nothing is tried again then), else PENDING with the summary, and
     * throws.
     */
    private Delivery deliver(UUID noticeId, UUID changeNoticeId, ChangeNoticeKind kind, ChangeFacts facts,
                             List<Target> targets, int affectedCompanies, int noOwner) {
        boolean late = kind != ChangeNoticeKind.REMINDER && facts.lateNotice();
        List<Target> ordered = targets.stream().sorted(BY_COMPANY_NAME).toList();
        int queued = 0;
        int alreadyTold = 0;
        int failed = 0;
        boolean withdrawn = false;
        RuntimeException firstFailure = null;
        for (Target target : ordered) {
            Map<String, Object> variables = ChangeNoticeEmail.variables(facts.kind(), kind, facts.title(),
                    facts.effectiveFrom(), late, target.ownerName(), target.recipient().companyName(), facts.changes(),
                    facts.reason(), target.vacancyCodes());
            try {
                Outcome outcome = writer.queue(noticeId, changeNoticeId, target.recipient(), variables);
                switch (outcome) {
                    case QUEUED -> queued++;
                    case ALREADY_TOLD -> alreadyTold++;
                    case WITHDRAWN -> withdrawn = true;
                }
            } catch (RuntimeException e) {
                failed++;
                if (firstFailure == null) {
                    firstFailure = e;
                }
                log.warn("Couldn't queue the {} notice {} for company {}: {}", kind, noticeId,
                        target.recipient().companyId(), e.getMessage());
            }
            if (withdrawn) {
                break;
            }
        }
        String summary = summary(kind, affectedCompanies, queued, alreadyTold, noOwner, failed, withdrawn);
        if (failed > 0 && !withdrawn) {
            transactions.executeWithoutResult(tx -> {
                PayrollChangeNotice row = lock(noticeId);
                if (!row.isDone()) {
                    row.markRun((int) recipients.countByNoticeId(noticeId), summary);
                }
            });
            throw new IllegalStateException("Couldn't queue the " + kind + " notice " + noticeId + " for " + failed
                    + " of " + companies(ordered.size()) + "; it stays PENDING and is tried again", firstFailure);
        }
        return new Delivery(queued, finish(noticeId, (row, told) -> row.markDone(clock.instant(), told, summary)));
    }

    /**
     * Writes the notice's end state under its row's lock, with its recipient count; a notice another run finished
     * meanwhile is kept. Returns the notice's summary.
     */
    private String finish(UUID noticeId, ObjIntConsumer<PayrollChangeNotice> change) {
        return transactions.execute(tx -> {
            PayrollChangeNotice row = lock(noticeId);
            if (!row.isDone()) {
                change.accept(row, (int) recipients.countByNoticeId(noticeId));
            }
            return row.getLastSummary();
        });
    }

    /** The notice row, read fresh and locked until the transaction ends (call it first in a new transaction). */
    private PayrollChangeNotice lock(UUID noticeId) {
        PayrollChangeNotice row = entityManager.find(PayrollChangeNotice.class, noticeId,
                LockModeType.PESSIMISTIC_WRITE);
        if (row == null) {
            throw new IllegalStateException("Payroll change notice " + noticeId + " doesn't exist");
        }
        return row;
    }

    // ================================================================================================ helpers

    /** The affected vacancies' codes by company (companies in the order first met, codes sorted). */
    static Map<UUID, List<String>> vacancyCodesByCompany(AffectedVacancies affected) {
        Map<UUID, List<String>> byCompany = new LinkedHashMap<>();
        for (RunningVacancy vacancy : affected.vacancies()) {
            if (vacancy.companyId() == null) {
                continue;
            }
            String code = vacancy.vacancyCode() != null ? vacancy.vacancyCode() : String.valueOf(vacancy.vacancyId());
            List<String> codes = byCompany.computeIfAbsent(vacancy.companyId(), id -> new ArrayList<>());
            if (!codes.contains(code)) {
                codes.add(code);
            }
        }
        byCompany.values().forEach(codes -> codes.sort(Comparator.naturalOrder()));
        return byCompany;
    }

    /**
     * The notice's summary, e.g. "Queued 4 emails; 1 affected company has no active owner to email.". Companies that
     * failed "will be tried again" only while the notice stays PENDING: a run that ends DONE (the change withdrawn
     * meanwhile) never says it.
     *
     * @param affectedCompanies the companies affected (CHANGE, REMINDER) or told before (WITHDRAWN)
     */
    static String summary(ChangeNoticeKind kind, int affectedCompanies, int queued, int alreadyTold, int noOwner,
                          int failed, boolean withdrawn) {
        if (affectedCompanies == 0) {
            return kind == ChangeNoticeKind.WITHDRAWN ? NOBODY_TOLD : NO_COMPANY_AFFECTED;
        }
        List<String> parts = new ArrayList<>();
        parts.add("Queued " + queued + (queued == 1 ? " email" : " emails"));
        if (alreadyTold > 0) {
            parts.add(companies(alreadyTold) + (alreadyTold == 1 ? " was" : " were") + " already told");
        }
        if (noOwner > 0) {
            parts.add(noOwner + (noOwner == 1 ? " affected company has" : " affected companies have")
                    + " no active owner to email");
        }
        if (failed > 0) {
            parts.add(failed + (withdrawn ? " failed" : " failed and will be tried again"));
        }
        if (withdrawn) {
            parts.add("the change was withdrawn meanwhile, so no other company was told");
        }
        return String.join("; ", parts) + ".";
    }

    private static String companies(int count) {
        return count + (count == 1 ? " company" : " companies");
    }

    /** One company to tell: who, the name to greet, and its vacancy codes to list. */
    private record Target(Recipient recipient, String ownerName, List<String> vacancyCodes) {
    }

    /** What telling the companies did: the emails queued, and the notice's summary. */
    private record Delivery(int queued, String summary) {
    }
}
