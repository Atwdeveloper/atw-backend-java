package in.anytimework.atwbackend.payroll.changenotice.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.Instant;
import java.util.UUID;

/**
 * One company told by one {@link PayrollChangeNotice} (table {@code payroll_change_notice_recipient}, V88; payroll
 * redesign step 2d): the company's name and the owner email the notice went to, as they were then, how many of the
 * company's vacancies the change touched, and when the email was queued.
 *
 * <p>A row is only ever added by {@link PayrollChangeNoticeRecipientRepository#insertIfAbsent}, in the same transaction
 * that queues the company's email (one per notice and company, so a re-run never emails a company twice), and never
 * changes afterwards.</p>
 */
@Getter
@Entity
@Table(name = "payroll_change_notice_recipient")
public class PayrollChangeNoticeRecipient extends BaseEntity {

    /** The notice ({@code payroll_change_notice}). */
    @Column(name = "notice_id", nullable = false, updatable = false)
    private UUID noticeId;

    /** The company told. */
    @Column(name = "company_id", nullable = false, updatable = false)
    private UUID companyId;

    /** The company's name when it was told. */
    @Column(name = "company_name", nullable = false, updatable = false, length = 255)
    private String companyName;

    /** The company owner's email the notice went to, as it was then. */
    @Column(name = "email", nullable = false, updatable = false, length = 320)
    private String email;

    /** How many of the company's running vacancies the change touched when the notice went out. */
    @Column(name = "vacancy_count", nullable = false, updatable = false)
    private int vacancyCount;

    /** When the email was queued in the outbox. */
    @Column(name = "queued_at", nullable = false, updatable = false)
    private Instant queuedAt;

    protected PayrollChangeNoticeRecipient() {
        // required by JPA; rows are added by PayrollChangeNoticeRecipientRepository#insertIfAbsent
    }
}
