package in.anytimework.atwbackend.payroll.changenotice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** The companies told by each payroll change notice ({@link PayrollChangeNoticeRecipient}, V88; payroll redesign step 2d). */
public interface PayrollChangeNoticeRecipientRepository extends JpaRepository<PayrollChangeNoticeRecipient, UUID> {

    /**
     * Adds the company to the notice's recipients unless it is already there, stamped queued now (the transaction's
     * start: the caller queues the email in the same transaction). The one-per-notice-and-company key makes this safe
     * when two runs reach the same company at once: the second adds nothing, and must then queue no email. 1 when it was
     * added, 0 when it was already there.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_change_notice_recipient (id, notice_id, company_id, company_name, email, "
            + "vacancy_count, queued_at, created_at, updated_at, created_by, version) "
            + "VALUES (gen_random_uuid(), :noticeId, :companyId, :companyName, :email, :vacancyCount, now(), now(), "
            + "now(), 'system', 0) "
            + "ON CONFLICT ON CONSTRAINT uq_payroll_change_notice_recipient DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("noticeId") UUID noticeId, @Param("companyId") UUID companyId,
                       @Param("companyName") String companyName, @Param("email") String email,
                       @Param("vacancyCount") int vacancyCount);

    /** The notice's recipients, by company name (then id, for a stable order). */
    List<PayrollChangeNoticeRecipient> findByNoticeIdOrderByCompanyNameAscCompanyIdAsc(UUID noticeId);

    /** How many companies the notice told. */
    long countByNoticeId(UUID noticeId);
}
