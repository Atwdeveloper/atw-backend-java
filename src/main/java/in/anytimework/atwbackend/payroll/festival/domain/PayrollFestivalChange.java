package in.anytimework.atwbackend.payroll.festival.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One add, change or delete of a company festival (payroll redesign step 2f; table {@code payroll_festival_change},
 * V97): the festival's history, with who and when, and the source of its change notice
 * ({@code payroll_change_notice.source_kind = 'FESTIVAL'}, {@code source_id} = this row's id). The title and the lines
 * are the words the notice sends, worked out when the change is saved, so the email says what was changed even when
 * a later change has followed. Never updated.
 */
@Getter
@Entity
@Table(name = "payroll_festival_change")
public class PayrollFestivalChange extends BaseEntity {

    /** The longest title ({@code payroll_festival_change.title}, VARCHAR(200)). */
    public static final int TITLE_MAX_LENGTH = 200;

    @Column(name = "festival_id", nullable = false, updatable = false)
    private UUID festivalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, updatable = false, length = 10)
    private FestivalChangeAction action;

    /** The date the change is about: the festival's date after the change (before it, for a delete). */
    @Column(name = "festival_date", nullable = false, updatable = false)
    private LocalDate festivalDate;

    @Column(name = "title", nullable = false, updatable = false, length = TITLE_MAX_LENGTH)
    private String title;

    /** The change in plain lines, one per line. */
    @Column(name = "lines", nullable = false, updatable = false, columnDefinition = "text")
    private String lines;

    @Column(name = "changed_by_admin_id", updatable = false)
    private UUID changedByAdminId;

    protected PayrollFestivalChange() {
        // required by JPA
    }

    private PayrollFestivalChange(UUID festivalId, FestivalChangeAction action, LocalDate festivalDate,
                                  String title, List<String> lines, UUID changedByAdminId) {
        this.festivalId = Objects.requireNonNull(festivalId, "festivalId");
        this.action = Objects.requireNonNull(action, "action");
        this.festivalDate = Objects.requireNonNull(festivalDate, "festivalDate");
        Objects.requireNonNull(title, "title");
        if (title.isBlank()) {
            throw new IllegalArgumentException("A festival change has a title");
        }
        this.title = title.length() <= TITLE_MAX_LENGTH ? title : title.substring(0, TITLE_MAX_LENGTH - 1) + "…";
        if (lines == null || lines.isEmpty() || lines.stream().anyMatch(l -> l == null || l.isBlank() || l.contains("\n"))) {
            throw new IllegalArgumentException("A festival change has at least one line, each on one line: " + lines);
        }
        this.lines = String.join("\n", lines);
        this.changedByAdminId = changedByAdminId;
    }

    /** A new history row; {@code changedByAdminId} is {@code null} for the system. */
    public static PayrollFestivalChange of(UUID festivalId, FestivalChangeAction action,
                                           LocalDate festivalDate, String title, List<String> lines,
                                           UUID changedByAdminId) {
        return new PayrollFestivalChange(festivalId, action, festivalDate, title, lines, changedByAdminId);
    }

    /** The change in plain lines, in order. */
    public List<String> lineList() {
        return List.copyOf(Arrays.asList(lines.split("\n")));
    }
}
