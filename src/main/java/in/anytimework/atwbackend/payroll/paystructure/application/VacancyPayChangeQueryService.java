package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersion;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChange;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.VacancyPayChangeStatus;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Reads a saved pay terms change of running vacancies (payroll redesign step 2e, table {@code vacancy_pay_change},
 * V89), for two readers:
 * <ul>
 *   <li><b>The change endpoints</b> ({@link #view}): what the change did, who saved it, when and why, its counts, every
 *       changed and skipped vacancy as saved, and whether it was cancelled. The GET of one change shows it, and the
 *       cancel returns it.</li>
 *   <li><b>The change notices</b> ({@link #noticeFacts}): the title, date and plain lines of the company owners'
 *       emails, whether the change still stands, and the vacancies it changed ({@code ChangeFactsReader}, case
 *       {@code VACANCY_PAY_CHANGE}).</li>
 * </ul>
 *
 * <p><b>Why the vacancies come from the change's details.</b> A cancel deletes the change's periods (they were never
 * used for pay) but keeps the change row, so the "withdrawn" notice and the reminders read the vacancies from the
 * {@code details} JSON saved with the change, never from the periods. The details are written by Jackson from
 * {@link VacancyPayChangeDetails} and read back here the same way.</p>
 *
 * <p><b>No reason in the notices.</b> The change's reason is internal (kept for the audit trail), like a Payroll
 * Settings change's, so {@link NoticeFacts} carries none; only the view shows it, to the Super Admin.</p>
 *
 * <p>Read-only; it joins the caller's transaction (the cancel reads its answer here, after cancelling). It depends on
 * repositories, the admin names and Jackson only, never on the pay terms service, so the change notices can use it
 * without closing a cycle of constructor dependencies.</p>
 */
@Service
@Transactional(readOnly = true)
public class VacancyPayChangeQueryService {

    /**
     * A lock break's only line when its details list no value. Never expected (a lock break changes 1 to 20 values,
     * each saved as a row), but a notice always has at least one line.
     */
    static final String NO_VALUE_LINES = "The company values of this vacancy change.";

    /** The arrow between a value before and after, as the other change notices print it. */
    private static final String ARROW = " → ";
    /** How a missing value prints in a lock break's line. */
    private static final String NONE = "none";

    private final VacancyPayChangeRepository changes;
    private final PayStructureVersionRepository versions;
    private final AdminActorLookupService adminActors;
    private final ObjectMapper objectMapper;

    public VacancyPayChangeQueryService(VacancyPayChangeRepository changes, PayStructureVersionRepository versions,
                                        AdminActorLookupService adminActors, ObjectMapper objectMapper) {
        this.changes = changes;
        this.versions = versions;
        this.adminActors = adminActors;
        this.objectMapper = objectMapper;
    }

    /**
     * What a change notice says about one saved change, without the vacancies it affects now (the change notices work
     * those out from {@code vacancyIds} when they send).
     *
     * @param title         what the change is, in a few words; the email's subject starts with it
     * @param effectiveFrom the change's first day
     * @param live          whether the change still stands: {@code true} while SAVED, {@code false} once cancelled
     * @param lines         the change in plain lines (at least one)
     * @param vacancyIds    the vacancies it changed, from its details (the skipped ones are left out)
     */
    public record NoticeFacts(String title, LocalDate effectiveFrom, boolean live, List<String> lines,
                              List<UUID> vacancyIds) {

        public NoticeFacts {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(effectiveFrom, "effectiveFrom");
            lines = lines == null ? List.of() : List.copyOf(lines);
            vacancyIds = vacancyIds == null ? List.of() : List.copyOf(vacancyIds);
        }
    }

    /**
     * One change, as the change endpoints show it: who saved it (and who cancelled it) by name, the number of the
     * version a move puts the vacancies on, and its details as saved.
     *
     * @throws ResourceNotFoundException when no change has this id
     */
    public PayChangeView view(UUID changeId) {
        Objects.requireNonNull(changeId, "changeId");
        VacancyPayChange change = changes.findById(changeId)
                .orElseThrow(() -> new ResourceNotFoundException("No pay terms change " + changeId + "."));
        Set<UUID> adminIds = new HashSet<>();
        if (change.getChangedByAdminId() != null) {
            adminIds.add(change.getChangedByAdminId());
        }
        if (change.getCancelledByAdminId() != null) {
            adminIds.add(change.getCancelledByAdminId());
        }
        Map<UUID, String> adminNames = adminActors.findNames(adminIds);
        // Nobody cancelled a SAVED change: no actor at all, rather than "System".
        boolean cancelled = change.getStatus() == VacancyPayChangeStatus.CANCELLED;
        return new PayChangeView(change.getId(), change.getChangeKind(), change.getScope(), change.getVacancyType(),
                change.getVacancyId(), change.getPayStructureVersionId(), versionNo(change), change.getEffectiveFrom(),
                change.getReason(), ActorRefs.fromAdminId(change.getChangedByAdminId(), adminNames),
                change.getCreatedAt(), change.getVacanciesChanged(), change.getVacanciesSkipped(),
                change.getWorkersToNotify(), change.getStatus(), change.getCancelledAt(),
                cancelled ? ActorRefs.fromAdminId(change.getCancelledByAdminId(), adminNames) : null,
                change.getCancelReason(), details(change));
    }

    /**
     * What the change notices say about one saved change (owner decision AW-3 of 27 Dec 2026: one notice per change,
     * one email per company):
     * <ul>
     *   <li>a move: "Pay terms change: {Type} Pay Structure version {n}", and two lines: which version the vacancies
     *       move to (in the present tense: every notice goes out before the date, and a withdrawn one names a change
     *       that never happened), and that company values stay where that version still allows them, otherwise its
     *       defaults apply (owner decision AW-1);</li>
     *   <li>a lock break: "Pay terms change: {vacancy code}", and the lines of each value it changes
     *       ({@link #valueLines}).</li>
     * </ul>
     * Live while SAVED. The vacancies are the changed ones in its details, so a cancelled change still names them.
     *
     * @return the facts; empty when no change has this id
     */
    public Optional<NoticeFacts> noticeFacts(UUID changeId) {
        Objects.requireNonNull(changeId, "changeId");
        return changes.findById(changeId).map(this::factsOf);
    }

    private NoticeFacts factsOf(VacancyPayChange change) {
        VacancyPayChangeDetails details = details(change);
        List<UUID> vacancyIds = details.changed().stream().map(VacancyPayChangeDetails.Changed::vacancyId)
                .filter(Objects::nonNull).distinct().toList();
        boolean live = change.getStatus() == VacancyPayChangeStatus.SAVED;
        return switch (change.getChangeKind()) {
            case MOVE -> moveFacts(change, live, vacancyIds);
            case LOCK_BREAK -> lockBreakFacts(change, details, live, vacancyIds);
            // The domain and V89's CHECK refuse it: a PUBLISH period never belongs to a saved change.
            case PUBLISH -> throw new IllegalStateException("Pay terms change " + change.getId()
                    + " has the kind PUBLISH, which only a vacancy's first period has");
        };
    }

    private NoticeFacts moveFacts(VacancyPayChange change, boolean live, List<UUID> vacancyIds) {
        Integer versionNo = versionNo(change);
        if (versionNo == null) {
            // The foreign key (ON DELETE RESTRICT) keeps the version while the change exists.
            throw new IllegalStateException("Pay terms change " + change.getId() + " moves to Pay Structure version "
                    + change.getPayStructureVersionId() + ", which doesn't exist");
        }
        String type = change.getVacancyType().label();
        return new NoticeFacts("Pay terms change: " + type + " Pay Structure version " + versionNo,
                change.getEffectiveFrom(), live,
                List.of("Your vacancies move to the " + type + " Pay Structure version " + versionNo + ".",
                        "Company values stay where version " + versionNo
                                + " still allows them; otherwise its defaults apply."),
                vacancyIds);
    }

    private NoticeFacts lockBreakFacts(VacancyPayChange change, VacancyPayChangeDetails details, boolean live,
                                       List<UUID> vacancyIds) {
        // A lock break changes one vacancy: the only changed row of its details.
        Optional<VacancyPayChangeDetails.Changed> vacancy = details.changed().stream().findFirst();
        String code = vacancy.map(VacancyPayChangeDetails.Changed::vacancyCode).filter(c -> !c.isBlank())
                .orElseGet(() -> String.valueOf(change.getVacancyId()));
        List<String> lines = new ArrayList<>();
        vacancy.ifPresent(v -> v.valueChanges().forEach(c -> lines.addAll(valueLines(c))));
        if (lines.isEmpty()) {
            lines.add(NO_VALUE_LINES);
        }
        return new NoticeFacts("Pay terms change: " + code, change.getEffectiveFrom(), live, lines, vacancyIds);
    }

    /**
     * The notice lines of one value a lock break changes: {@code {name}: {before} → {after}} followed by its unit when
     * known (e.g. {@code Night Shift Allowance: 30 → 45.5 (₹ per night shift)}), and, when its Overtime "starts
     * after" hours change, {@code {name} starts after: {h1} h → {h2} h}. When only the hours change, the value line is
     * left out: it would read "2 → 2" and suggest a change that isn't there. A missing value or hours print as
     * {@code none}.
     */
    static List<String> valueLines(PayValueChange change) {
        boolean valueChanges = !sameValue(change.before(), change.after());
        boolean hoursChange = !Objects.equals(change.startsAfterBefore(), change.startsAfterAfter());
        List<String> lines = new ArrayList<>(2);
        if (valueChanges || !hoursChange) {
            // A unit change shows the old number in its own unit (a lock break never changes a unit; a move might).
            String before = change.unitLabelBefore() == null ? plain(change.before())
                    : plain(change.before()) + unit(change.unitLabelBefore());
            lines.add(change.name() + ": " + before + ARROW + plain(change.after()) + unit(change.unitLabel()));
        }
        if (hoursChange) {
            lines.add(change.name() + " starts after: " + hours(change.startsAfterBefore()) + ARROW
                    + hours(change.startsAfterAfter()));
        }
        return lines;
    }

    /** A value as the notice lines print it: no trailing zeros, never in exponent form ({@code 45.50} reads 45.5). */
    static String plain(BigDecimal value) {
        return value == null ? NONE : value.stripTrailingZeros().toPlainString();
    }

    private static boolean sameValue(BigDecimal before, BigDecimal after) {
        return before == null ? after == null : after != null && before.compareTo(after) == 0;
    }

    private static String hours(Integer hours) {
        return hours == null ? NONE : hours + " h";
    }

    /**
     * The unit after a value line, with its leading space; empty when unknown. The Pay Structure's unit labels carry
     * their own brackets ({@code (₹ per night shift)}, {@code (%)}, {@code (×)}: {@code PayUnits.unitLabel}), so a
     * label already in brackets isn't bracketed again.
     */
    private static String unit(String unitLabel) {
        if (unitLabel == null || unitLabel.isBlank()) {
            return "";
        }
        String label = unitLabel.strip();
        return label.startsWith("(") && label.endsWith(")") ? " " + label : " (" + label + ")";
    }

    /** The number of the version a move puts the vacancies on; {@code null} for a lock break (it names none). */
    private Integer versionNo(VacancyPayChange change) {
        UUID versionId = change.getPayStructureVersionId();
        return versionId == null ? null
                : versions.findById(versionId).map(PayStructureVersion::getVersionNo).orElse(null);
    }

    /**
     * The change's details as saved. Details that can't be read are a broken row (the save always writes them with
     * Jackson from {@link VacancyPayChangeDetails}): this fails loudly rather than show, or tell companies about, a
     * change with no vacancies.
     */
    private VacancyPayChangeDetails details(VacancyPayChange change) {
        VacancyPayChangeDetails details;
        try {
            details = objectMapper.readValue(change.getDetails(), VacancyPayChangeDetails.class);
        } catch (JacksonException e) {
            throw new IllegalStateException("The details of pay terms change " + change.getId() + " can't be read", e);
        }
        return details != null ? details : new VacancyPayChangeDetails(List.of(), List.of());
    }
}
