package in.anytimework.atwbackend.payroll.credit.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

/**
 * Where payroll stands with each late government notice ({@link PayrollLateNoticeArrears}, V85; plan §18 AT-10). The
 * id is the notice's statutory category version id: {@code findById} reads one notice's row, {@code findAllById} the
 * rows of a list of notices in one query.
 */
public interface PayrollLateNoticeArrearsRepository extends JpaRepository<PayrollLateNoticeArrears, UUID> {

    /**
     * Adds the notice's row as PENDING unless it already exists: the first time payroll looks at a notice. The primary
     * key makes this safe when two passes start at the same moment (the second adds nothing), and an existing row keeps
     * its state. 1 when it was added, 0 when it was already there.
     *
     * @param versionId the late notice's statutory category version id (it must exist: the key's foreign key)
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "INSERT INTO payroll_late_notice_arrears (statutory_category_version_id, status, created_at, "
            + "updated_at, created_by, version) VALUES (:id, 'PENDING', now(), now(), 'system', 0) "
            + "ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int insertIfAbsent(@Param("id") UUID versionId);
}
