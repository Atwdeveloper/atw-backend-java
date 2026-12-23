package in.anytimework.atwbackend.attendance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import org.hibernate.annotations.UuidGenerator;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.UUID;

/**
 * One EDITED field on one {@link Attendance} row - old value, new value, who, when, why. Append-only:
 * never updated once written (a later correction is always a NEW row, never a rewrite of a previous one's
 * own {@code oldValue}/{@code newValue}) - see {@code V54__attendance_manual_and_leave.sql}'s own comment.
 * Deliberately the first entity in this codebase that does NOT extend {@code shared.persistence.BaseEntity}:
 * no {@code updatedAt}/{@code updatedBy}/{@code version} - optimistic-locking and last-modified tracking
 * are meaningless for a row that is, by construction, never modified. Still uses Spring Data's {@code
 * @CreatedDate} auditing for {@link #createdAt} (consistent with every other timestamp in this codebase),
 * just without the sibling fields that only matter for a row that can change after creation.
 *
 * <p>{@code oldValue}/{@code newValue} are plain stringified values, not typed per-field - a generic log
 * for ANY attendance field a future edit path might touch (today: only {@code checkOutAt}, when an approver moves a
 * forgotten check-out earlier - {@code AttendanceApprovalService.approve}). {@code attendanceId} is a plain
 * UUID with a real DB foreign key (ON DELETE CASCADE - see the migration) but no JPA relationship back to
 * {@link Attendance} - this module owns both tables, so this is an intra-module reference kept as plain
 * as every cross-module one, consistent with this codebase's "no JPA relationship between satellite/audit
 * tables and their parent" convention (e.g. {@code vacancy_status_history}).</p>
 */
@Getter
@Entity
@Table(name = "attendance_adjustment")
@EntityListeners(AuditingEntityListener.class)
public class AttendanceAdjustment {

    @Id
    @UuidGenerator
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "attendance_id", nullable = false, updatable = false)
    private UUID attendanceId;

    @Column(name = "field_name", nullable = false, updatable = false, length = 50)
    private String fieldName;

    @Column(name = "old_value", updatable = false, length = 255)
    private String oldValue;

    @Column(name = "new_value", nullable = false, updatable = false, length = 255)
    private String newValue;

    @Column(name = "changed_by_admin_id", nullable = false, updatable = false)
    private UUID changedByAdminId;

    @Column(name = "reason", updatable = false, length = 500)
    private String reason;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AttendanceAdjustment() {
        // required by JPA
    }

    /** One audit row. {@code oldValue} is nullable (a field going from "never set" to a value still deserves an audit trail); {@code newValue} is always recorded. {@code reason} is optional free text (e.g. why an admin edited a forgotten-checkout's time). */
    public AttendanceAdjustment(UUID attendanceId, String fieldName, String oldValue, String newValue,
                                UUID changedByAdminId, String reason) {
        this.attendanceId = attendanceId;
        this.fieldName = fieldName;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.changedByAdminId = changedByAdminId;
        this.reason = reason;
    }
}
