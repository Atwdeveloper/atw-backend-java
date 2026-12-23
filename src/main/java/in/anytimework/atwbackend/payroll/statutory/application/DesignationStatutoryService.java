package in.anytimework.atwbackend.payroll.statutory.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService;
import in.anytimework.atwbackend.masterdata.application.lookup.DesignationSummary;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySetting;
import in.anytimework.atwbackend.payroll.statutory.domain.DesignationStatutorySettingRepository;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategory;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryCategoryRepository;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Designation statutory switches (plan §4.2 condition 3, §7 "follow the date", V72): view, schedule a change from a
 * future date, cancel a change before its date. "No row = On". Same rules and texts as Payroll Settings: a reason, a
 * future date, one live row per category and date, and never "the value already in force on that date".
 *
 * <p><b>Flow:</b> {@code AdminDesignationStatutoryController} → this service → {@link DesignationStatutorySettingRepository}
 * → PostgreSQL. The designation itself is masterdata's: read through {@link DesignationLookupService} (404 when
 * unknown). Changes for one designation take one advisory lock, so two Super Admins can't schedule the same
 * category and date at once (the partial unique index is the backstop).</p>
 */
@Service
@Transactional(readOnly = true)
public class DesignationStatutoryService {

    static final String REASON_REQUIRED = "Reason is required.";
    static final int REASON_MAX_LENGTH = 500;
    static final String PICK_A_FUTURE_DATE = "Pick a future date.";
    static final String PICK_A_CATEGORY = "Pick at least one category to switch.";
    static final String CANCELLED_MESSAGE = "Scheduled change cancelled.";

    private final DesignationStatutorySettingRepository switches;
    private final StatutoryCategoryRepository categories;
    private final DesignationLookupService designationLookup;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    public DesignationStatutoryService(DesignationStatutorySettingRepository switches, StatutoryCategoryRepository categories,
                                       DesignationLookupService designationLookup,
                                       AdminActorLookupService adminActorLookup, Clock clock) {
        this.switches = switches;
        this.categories = categories;
        this.designationLookup = designationLookup;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    /** Every category in tab order with the switch in force on {@code asOf} (default today) and the later changes. */
    public DesignationStatutoryView view(UUID designationId, LocalDate asOf) {
        DesignationSummary designation = designationLookup.get(designationId);
        return view(designation, asOf != null ? asOf : today());
    }

    @Transactional
    public DesignationStatutoryChangeResult schedule(UUID designationId, ScheduleDesignationSwitchCommand command) {
        Objects.requireNonNull(command, "command");
        DesignationSummary designation = designationLookup.get(designationId);
        switches.acquireWriteLock(lockKey(designationId));
        Map<UUID, StatutoryCategory> categoryById = categoriesById();
        LocalDate from = command.effectiveFrom();
        List<DesignationSwitchChange> changes = command.switches() == null ? List.of() : command.switches();

        List<ApiError.FieldError> problems = new ArrayList<>();
        String reason = PayText.cleanName(command.reason());
        if (reason.isEmpty()) {
            problems.add(new ApiError.FieldError("reason", REASON_REQUIRED));
        } else if (reason.length() > REASON_MAX_LENGTH) {
            problems.add(new ApiError.FieldError("reason", "Reason can have at most " + REASON_MAX_LENGTH + " characters."));
        }
        if (from == null || !from.isAfter(today())) {
            problems.add(new ApiError.FieldError("effectiveFrom", PICK_A_FUTURE_DATE));
        }
        if (changes.isEmpty()) {
            problems.add(new ApiError.FieldError("switches", PICK_A_CATEGORY));
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < changes.size(); i++) {
            DesignationSwitchChange change = changes.get(i);
            StatutoryCategory category = change == null ? null : categoryById.get(change.statutoryCategoryId());
            if (category == null) {
                problems.add(new ApiError.FieldError("switches[" + i + "].statutoryCategoryId", "Unknown statutory category."));
                continue;
            }
            if (!seen.add(category.getId())) {
                problems.add(new ApiError.FieldError("switches[" + i + "].statutoryCategoryId",
                        category.getName() + " is listed twice."));
            }
            if (change.enabled() == null) {
                problems.add(new ApiError.FieldError("switches[" + i + "].enabled", "Choose On or Off for " + category.getName() + "."));
            }
        }
        throwIfProblems(problems);

        List<DesignationStatutorySetting> live = liveRows(designationId);
        for (int i = 0; i < changes.size(); i++) {
            DesignationSwitchChange change = changes.get(i);
            StatutoryCategory category = categoryById.get(change.statutoryCategoryId());
            boolean taken = live.stream().anyMatch(r -> r.getStatutoryCategoryId().equals(category.getId())
                    && r.getEffectiveFrom().equals(from));
            if (taken) {
                problems.add(new ApiError.FieldError("switches[" + i + "].statutoryCategoryId", "A change for "
                        + category.getName() + " from " + PayText.date(from) + " is already scheduled. Cancel it first."));
            } else if (enabledOn(live, category.getId(), from) == change.enabled()) {
                problems.add(new ApiError.FieldError("switches[" + i + "].enabled", category.getName() + " is already "
                        + onOff(change.enabled()) + " on " + PayText.date(from) + "."));
            }
        }
        throwIfProblems(problems);

        List<String> parts = new ArrayList<>();
        for (DesignationSwitchChange change : changes) {
            StatutoryCategory category = categoryById.get(change.statutoryCategoryId());
            switches.save(new DesignationStatutorySetting(designationId, category.getId(), change.enabled(), from, reason));
            parts.add(category.getName() + " " + onOff(change.enabled()));
        }
        String message = "From " + PayText.date(from) + ", " + designation.name() + ": " + String.join(", ", parts)
                + ". Until then the current switches stay.";
        return new DesignationStatutoryChangeResult(view(designation, today()), message, List.of());
    }

    @Transactional
    public DesignationStatutoryChangeResult cancel(UUID designationId, UUID switchId) {
        DesignationSummary designation = designationLookup.get(designationId);
        switches.acquireWriteLock(lockKey(designationId));
        DesignationStatutorySetting row = switches.findById(switchId)
                .filter(r -> r.getDesignationId().equals(designationId))
                .orElseThrow(() -> new ResourceNotFoundException("Designation switch change not found"));
        if (!row.isLive()) {
            throw new BusinessRuleException("This change was already cancelled.");
        }
        if (!row.getEffectiveFrom().isAfter(today())) {
            throw new BusinessRuleException("This switch is in force since " + PayText.date(row.getEffectiveFrom())
                    + ". A switch in force can't be cancelled; schedule a new change instead.");
        }
        List<String> warnings = liveRows(designationId).stream()
                .filter(r -> r.getStatutoryCategoryId().equals(row.getStatutoryCategoryId())
                        && r.getEffectiveFrom().isAfter(row.getEffectiveFrom()))
                .map(later -> "The later change from " + PayText.date(later.getEffectiveFrom()) + " was scheduled "
                        + "while this one was, so check that it still makes sense.")
                .toList();
        row.cancel();
        switches.save(row);
        return new DesignationStatutoryChangeResult(view(designation, today()), CANCELLED_MESSAGE, warnings);
    }

    // ================================================================================================== helpers

    private DesignationStatutoryView view(DesignationSummary designation, LocalDate date) {
        List<DesignationStatutorySetting> live = liveRows(designation.id());
        Map<UUID, String> names = adminNames(live);
        List<DesignationStatutoryCategoryView> views = new ArrayList<>();
        for (StatutoryCategory category : categories.findAllByOrderByDisplayOrderAscNameAsc()) {
            DesignationStatutorySetting current = null;
            List<DesignationSwitchRowView> upcoming = new ArrayList<>();
            for (DesignationStatutorySetting row : live) {
                if (!row.getStatutoryCategoryId().equals(category.getId())) {
                    continue;
                }
                if (row.getEffectiveFrom().isAfter(date)) {
                    upcoming.add(rowView(row, names));
                } else {
                    current = row;
                }
            }
            views.add(new DesignationStatutoryCategoryView(category.getId(), category.getCode(), category.getName(),
                    current == null || current.isEnabled(), current == null ? null : rowView(current, names), upcoming));
        }
        return new DesignationStatutoryView(designation.id(), designation.name(), date, views);
    }

    /** "No row = On": the newest live row on or before {@code date} decides. {@code live} is in date order. */
    private static boolean enabledOn(List<DesignationStatutorySetting> live, UUID categoryId, LocalDate date) {
        boolean enabled = true;
        for (DesignationStatutorySetting row : live) {
            if (row.getStatutoryCategoryId().equals(categoryId) && !row.getEffectiveFrom().isAfter(date)) {
                enabled = row.isEnabled();
            }
        }
        return enabled;
    }

    private List<DesignationStatutorySetting> liveRows(UUID designationId) {
        return switches.findByDesignationIdOrderByEffectiveFromAscCreatedAtAsc(designationId).stream()
                .filter(DesignationStatutorySetting::isLive).toList();
    }

    private Map<UUID, StatutoryCategory> categoriesById() {
        return categories.findAll().stream().collect(Collectors.toMap(StatutoryCategory::getId, Function.identity()));
    }

    private static DesignationSwitchRowView rowView(DesignationStatutorySetting row, Map<UUID, String> names) {
        return new DesignationSwitchRowView(row.getId(), row.isEnabled(), row.getEffectiveFrom(), row.getReason(),
                row.getStatus(), ActorRefs.fromAuditString(row.getCreatedBy(), names), row.getCreatedAt());
    }

    private Map<UUID, String> adminNames(Collection<DesignationStatutorySetting> rows) {
        Set<UUID> ids = ActorRefs.parseableAdminIds(rows.stream().map(DesignationStatutorySetting::getCreatedBy).toList());
        return ids.isEmpty() ? Map.of() : adminActorLookup.findNames(ids);
    }

    private static void throwIfProblems(List<ApiError.FieldError> problems) {
        if (!problems.isEmpty()) {
            String message = problems.size() == 1 ? problems.get(0).message()
                    : "The change has " + problems.size() + " problems. Fix them and try again.";
            throw new BusinessRuleException(message, problems);
        }
    }

    private static String onOff(boolean enabled) {
        return enabled ? "On" : "Off";
    }

    /** One advisory-lock key per designation (a collision only makes two changes wait for each other). */
    private static long lockKey(UUID designationId) {
        return designationId.getMostSignificantBits() ^ designationId.getLeastSignificantBits();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
