package in.anytimework.atwbackend.payroll.paystructure.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * One version of a Pay Structure (plan §8.2, §9.2): a DRAFT that an admin edits, or an ACTIVE version in force from
 * {@code effectiveFrom}. Together with its component rows, base items, ticks and switch row it is a FULL snapshot,
 * so a vacancy that used version 3 can always be priced exactly as version 3 said.
 *
 * <p>Rules the database enforces as well (V69): at most one DRAFT per structure; at most one ACTIVE version per
 * structure per date; a DRAFT has no date and no activation fields; an ACTIVE version has both. An ACTIVE version is
 * never edited again, so the mutators below refuse to run on one.</p>
 */
@Getter
@Entity
@Table(name = "pay_structure_version")
public class PayStructureVersion extends BaseEntity {

    @Column(name = "pay_structure_id", nullable = false, updatable = false)
    private UUID payStructureId;

    /** 1, 2, 3, ... per structure. A discarded draft's number is reused by the next draft (design D20). */
    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private PayStructureVersionState state;

    @Column(name = "effective_from")
    private LocalDate effectiveFrom;

    @Column(name = "activated_at")
    private Instant activatedAt;

    /** The admin who activated it; NULL for the seeded versions, which the screens show as "System". */
    @Column(name = "activated_by")
    private UUID activatedBy;

    @Column(name = "note", length = 500)
    private String note;

    protected PayStructureVersion() {
        // required by JPA
    }

    private PayStructureVersion(UUID payStructureId, int versionNo, String note) {
        this.payStructureId = Objects.requireNonNull(payStructureId, "payStructureId");
        this.versionNo = versionNo;
        this.state = PayStructureVersionState.DRAFT;
        this.note = note;
    }

    /** A new, empty DRAFT. The caller copies the content in and picks {@code versionNo} (max + 1, design D19). */
    public static PayStructureVersion createDraft(UUID payStructureId, int versionNo, String note) {
        return new PayStructureVersion(payStructureId, versionNo, note);
    }

    /**
     * Makes this draft ACTIVE from {@code effectiveFrom}. Every argument is stored as given, the note included (pass
     * {@link #getNote()} to keep the draft's note). The caller checks the date rules first (design D5).
     */
    public void activate(LocalDate effectiveFrom, Instant activatedAt, UUID activatedBy, String note) {
        requireDraft();
        this.state = PayStructureVersionState.ACTIVE;
        this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
        this.activatedAt = Objects.requireNonNull(activatedAt, "activatedAt");
        this.activatedBy = activatedBy;
        this.note = note;
    }

    /** Changes the draft's note (Copy writes one). */
    public void changeNote(String newNote) {
        requireDraft();
        this.note = newNote;
    }

    public boolean isDraft() {
        return state == PayStructureVersionState.DRAFT;
    }

    public boolean isActive() {
        return state == PayStructureVersionState.ACTIVE;
    }

    private void requireDraft() {
        if (state != PayStructureVersionState.DRAFT) {
            throw new IllegalStateException("Version " + versionNo + " is " + state + "; only a draft can change");
        }
    }
}
