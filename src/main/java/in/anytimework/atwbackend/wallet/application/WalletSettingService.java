package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.identity.application.lookup.AdminActorLookupService;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActorRefs;
import in.anytimework.atwbackend.wallet.domain.WalletSetting;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import in.anytimework.atwbackend.wallet.domain.WalletSettingRepository;
import in.anytimework.atwbackend.wallet.domain.WalletSettingStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Wallet settings (wallet v1, build spec D16): every key with the value in force and the changes scheduled after it,
 * one key's history, scheduling a change from a future date, and cancelling a change still ahead. The same rules and
 * texts as payroll's settings, made simpler: one number per key, no preview and no notices to companies.
 *
 * <p><b>Flow:</b> {@code AdminWalletSettingController} → this service → {@link WalletSettingRepository} →
 * PostgreSQL. Withdrawals read the values with {@link WalletSettingReader}.</p>
 *
 * <p><b>Transactions:</b> reads are read-only. Each write is one transaction that first takes the wallet settings
 * advisory lock, so two Super Admins changing settings at once run one after the other and the checks that read other
 * rows (one live change per date, "not the value already in force") stay correct. Rows are never edited: a cancel
 * only moves a future row to CANCELLED.</p>
 *
 * <p><b>Who did it:</b> JPA auditing fills {@code created_by}, and {@code updated_by} on a cancel, with the admin's
 * id, as for payroll's settings. Nothing goes to the admin audit log (build spec D17).</p>
 */
@Service
@Transactional(readOnly = true)
public class WalletSettingService {

    /** The one advisory-lock key every wallet settings write takes: the ASCII bytes of "WALSETNG". */
    static final long WRITE_LOCK_KEY = 0x57414C5345544E47L;

    static final String REASON_REQUIRED = "Reason is required.";
    static final String PICK_A_FUTURE_DATE = "Pick a future date.";
    static final String ENTER_A_VALID_NUMBER = "Enter a valid number.";
    static final String CANCELLED_MESSAGE = "Scheduled change cancelled.";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    /**
     * A run of whitespace as people paste it: every Unicode White_Space character (no-break spaces included) and
     * U+FEFF, the rule payroll's {@code PayText.cleanName} uses (payroll-internal, so copied here).
     */
    private static final Pattern WHITESPACE_RUN = Pattern.compile("[\\p{IsWhite_Space}\\x{FEFF}]+");

    private final WalletSettingRepository settings;
    private final AdminActorLookupService adminActorLookup;
    private final Clock clock;

    public WalletSettingService(WalletSettingRepository settings, AdminActorLookupService adminActorLookup,
                                Clock clock) {
        this.settings = settings;
        this.adminActorLookup = adminActorLookup;
        this.clock = clock;
    }

    // ================================================================================================== reads

    /**
     * For every key in screen order: the value in force on {@code asOf} (default today, India time), marked
     * {@code inForce}, then the live changes after that date, nearest first, marked {@code upcoming}. A key with no
     * value on that date shows only its later changes.
     */
    public List<WalletSettingView> list(LocalDate asOf) {
        LocalDate date = asOf != null ? asOf : today();
        Map<WalletSettingKey, List<WalletSetting>> live = liveRowsByKey();
        Map<UUID, String> names = adminNames(live.values().stream().flatMap(List::stream).toList());
        List<WalletSettingView> views = new ArrayList<>();
        for (WalletSettingKey key : WalletSettingKey.values()) {
            List<WalletSetting> rows = live.getOrDefault(key, List.of());
            WalletSetting current = inForceOn(rows, date);
            if (current != null) {
                views.add(view(current, date, current.getId(), names));
            }
            for (WalletSetting row : rows) {
                if (row.getEffectiveFrom().isAfter(date)) {
                    views.add(view(row, date, null, names));
                }
            }
        }
        return views;
    }

    /**
     * One key's whole history, newest date first, cancelled changes included, with who made and who cancelled each
     * change. {@code inForce} and {@code upcoming} are as of today.
     */
    public List<WalletSettingView> history(WalletSettingKey key) {
        List<WalletSetting> rows = settings.findBySettingKeyOrderByEffectiveFromDescCreatedAtDesc(
                Objects.requireNonNull(key, "key"));
        LocalDate today = today();
        WalletSetting current = inForceOn(rows, today);
        UUID currentId = current == null ? null : current.getId();
        Map<UUID, String> names = adminNames(rows);
        return rows.stream().map(row -> view(row, today, currentId, names)).toList();
    }

    // ================================================================================================== writes

    /**
     * "Schedule a change": a new row for the key from a future date, with a reason. Every problem with the reason, the
     * date and the value is collected and returned at once (422, one field error each); once those pass, one live
     * change per date and "not the value already in force on that date" are checked.
     */
    @Transactional
    public WalletSettingChangeResult schedule(WalletSettingChangeCommand command) {
        Objects.requireNonNull(command, "command");
        WalletSettingKey key = Objects.requireNonNull(command.key(), "key");
        settings.acquireWriteLock(WRITE_LOCK_KEY);
        BigDecimal value = evaluate(command);
        WalletSetting saved = settings.save(new WalletSetting(key, value, command.effectiveFrom(),
                cleanText(command.reason())));
        String message = key.label() + " changes to " + key.format(value) + " from " + date(command.effectiveFrom())
                + ". Until then the current value stays.";
        return new WalletSettingChangeResult(view(saved, today(), null, adminNames(List.of(saved))), message,
                List.of());
    }

    /**
     * Cancels a change whose date is still ahead. It is kept as CANCELLED for the history, and its date is free again.
     * Later changes of the same key come back as warnings to check: they were scheduled while this one was.
     */
    @Transactional
    public WalletSettingChangeResult cancel(UUID id) {
        Objects.requireNonNull(id, "id");
        settings.acquireWriteLock(WRITE_LOCK_KEY);
        WalletSetting row = settings.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Wallet setting change not found"));
        if (!row.isLive()) {
            throw new BusinessRuleException("This change was already cancelled.");
        }
        LocalDate today = today();
        if (!row.getEffectiveFrom().isAfter(today)) {
            throw new BusinessRuleException("This value is in force since " + date(row.getEffectiveFrom())
                    + ". A value in force can't be cancelled; schedule a new change instead.");
        }
        List<String> warnings = settings.findBySettingKeyAndStatusAndEffectiveFromGreaterThanOrderByEffectiveFromAsc(
                        row.getSettingKey(), WalletSettingStatus.ACTIVE, row.getEffectiveFrom()).stream()
                .map(later -> "The later change from " + date(later.getEffectiveFrom()) + " was scheduled "
                        + "while this one was, so check that it still makes sense.")
                .toList();
        row.cancel();
        // Flushed now: auditing fills updated_by / updated_at (who cancelled it, and when) at the flush.
        WalletSetting saved = settings.saveAndFlush(row);
        return new WalletSettingChangeResult(view(saved, today, null, adminNames(List.of(saved))), CANCELLED_MESSAGE,
                warnings);
    }

    // ================================================================================================== checks

    /**
     * Payroll's settings rules with its texts: a reason, a future date (tomorrow or later, India time) and a value
     * that fits the key; then, once those pass, one live change per date and not the value already in force on that
     * date. Returns the value with the key's decimals (2 for rupees, none for a count).
     */
    private BigDecimal evaluate(WalletSettingChangeCommand command) {
        WalletSettingKey key = command.key();
        LocalDate from = command.effectiveFrom();
        List<ApiError.FieldError> problems = new ArrayList<>();

        if (cleanText(command.reason()).isEmpty()) {
            problems.add(new ApiError.FieldError("reason", REASON_REQUIRED));
        }
        if (from == null || !from.isAfter(today())) {
            problems.add(new ApiError.FieldError("effectiveFrom", PICK_A_FUTURE_DATE));
        }
        String valueProblem = valueProblem(key, command.value());
        if (valueProblem != null) {
            problems.add(new ApiError.FieldError("value", valueProblem));
        }
        throwIfProblems(problems);

        BigDecimal value = command.value().setScale(key.maxDecimals(), RoundingMode.UNNECESSARY);
        Optional<WalletSetting> onOrBefore = settings
                .findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                        key, WalletSettingStatus.ACTIVE, from);
        if (onOrBefore.isPresent() && onOrBefore.get().getEffectiveFrom().equals(from)) {
            problems.add(new ApiError.FieldError("effectiveFrom", "A change from " + date(from)
                    + " is already scheduled. Cancel it first."));
        } else if (onOrBefore.isPresent() && onOrBefore.get().getSettingValue().compareTo(value) == 0) {
            problems.add(new ApiError.FieldError("value", "That is already the value on " + date(from) + "."));
        }
        throwIfProblems(problems);
        return value;
    }

    /**
     * The value's problem in the screen's words, or {@code null} when it fits the key: a number, whole for a count,
     * at most 2 decimals for rupees, and inside the key's limits (both ends allowed).
     */
    private static String valueProblem(WalletSettingKey key, BigDecimal value) {
        if (value == null) {
            return ENTER_A_VALID_NUMBER;
        }
        int decimals = Math.max(value.stripTrailingZeros().scale(), 0);
        if (key.wholeNumber() && decimals > 0) {
            return key.label() + " must be a whole number.";
        }
        if (decimals > key.maxDecimals()) {
            return key.label() + " can have at most " + key.maxDecimals() + " decimals.";
        }
        if (value.compareTo(key.min()) < 0 || value.compareTo(key.max()) > 0) {
            return key.label() + " must be between " + key.format(key.min()) + " and " + key.format(key.max()) + ".";
        }
        return null;
    }

    private static void throwIfProblems(List<ApiError.FieldError> problems) {
        if (problems.isEmpty()) {
            return;
        }
        String message = problems.size() == 1 ? problems.get(0).message()
                : "The change has " + problems.size() + " problems. Fix them and try again.";
        throw new BusinessRuleException(message, problems);
    }

    // ================================================================================================== helpers

    /** The live rows by key, of the keys this version knows only (rows of a key added later are never loaded). */
    private Map<WalletSettingKey, List<WalletSetting>> liveRowsByKey() {
        Map<WalletSettingKey, List<WalletSetting>> byKey = new EnumMap<>(WalletSettingKey.class);
        for (WalletSetting row : settings.findByStatusAndSettingKeyInOrderByEffectiveFromAsc(WalletSettingStatus.ACTIVE,
                EnumSet.allOf(WalletSettingKey.class))) {
            byKey.computeIfAbsent(row.getSettingKey(), k -> new ArrayList<>()).add(row);
        }
        return byKey;
    }

    /** The live row in force on {@code date}: the one with the latest date on or before it; {@code null} for none. */
    private static WalletSetting inForceOn(Collection<WalletSetting> rows, LocalDate date) {
        WalletSetting current = null;
        for (WalletSetting row : rows) {
            if (row.isLive() && !row.getEffectiveFrom().isAfter(date)
                    && (current == null || row.getEffectiveFrom().isAfter(current.getEffectiveFrom()))) {
                current = row;
            }
        }
        return current;
    }

    /**
     * {@code inForceId} is the row in force on {@code date} ({@code null} when the caller knows it isn't this one);
     * {@code upcoming} is a live row after {@code date}. Cancelled rows carry who cancelled them and when.
     */
    private static WalletSettingView view(WalletSetting row, LocalDate date, UUID inForceId, Map<UUID, String> names) {
        WalletSettingKey key = row.getSettingKey();
        boolean cancelled = row.getStatus() == WalletSettingStatus.CANCELLED;
        return new WalletSettingView(row.getId(), key,
                row.getSettingValue().setScale(key.maxDecimals(), RoundingMode.HALF_UP), row.getEffectiveFrom(),
                row.getStatus(), row.getReason(), ActorRefs.fromAuditString(row.getCreatedBy(), names),
                row.getCreatedAt(), cancelled ? ActorRefs.fromAuditString(row.getUpdatedBy(), names) : null,
                cancelled ? row.getUpdatedAt() : null, row.getId().equals(inForceId),
                row.isLive() && row.getEffectiveFrom().isAfter(date));
    }

    /** The names of the admins who made (and, for a cancelled row, cancelled) these rows, read once. */
    private Map<UUID, String> adminNames(Collection<WalletSetting> rows) {
        List<String> auditors = new ArrayList<>();
        for (WalletSetting row : rows) {
            auditors.add(row.getCreatedBy());
            if (!row.isLive()) {
                auditors.add(row.getUpdatedBy());
            }
        }
        Set<UUID> ids = ActorRefs.parseableAdminIds(auditors);
        return ids.isEmpty() ? Map.of() : adminActorLookup.findNames(ids);
    }

    /** Trimmed, every run of whitespace made one space; {@code ""} for {@code null}. */
    private static String cleanText(String text) {
        return text == null ? "" : WHITESPACE_RUN.matcher(text).replaceAll(" ").trim();
    }

    private static String date(LocalDate date) {
        return DATE.format(date);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }
}
