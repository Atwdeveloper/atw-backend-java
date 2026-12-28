package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerRepository extends JpaRepository<Partner, UUID>, JpaSpecificationExecutor<Partner> {

    /** "Is this mobile number used by a live partner?" - live = any status except the given one (TERMINATED). */
    boolean existsByMobileNumberAndStatusNot(String mobileNumber, PartnerStatus excludedStatus);

    boolean existsByMobileNumberAndStatusNotAndIdNot(String mobileNumber, PartnerStatus excludedStatus, UUID id);

    boolean existsByEmailAndStatusNot(String email, PartnerStatus excludedStatus);

    boolean existsByEmailAndStatusNotAndIdNot(String email, PartnerStatus excludedStatus, UUID id);

    /**
     * Row lock ({@code SELECT ... FOR UPDATE}) on one partner. Every write that depends on the partner's
     * status (status changes, KYC changes, rule assignments, profile edits) takes it first, so a check like
     * "KYC is verified" or "partner is not TERMINATED" cannot be invalidated by a parallel request before
     * this transaction commits.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Partner p where p.id = :id")
    Optional<Partner> findByIdForUpdate(@Param("id") UUID id);

    /** Atomic, gap-tolerant source for partner_code - see PartnerService.generatePartnerCode. */
    @Query(value = "SELECT nextval('partner_code_seq')", nativeQuery = true)
    long nextPartnerCodeSequenceValue();

    /** Ids only (never whole rows) of every partner not in the given status - used by bulk rule application. */
    @Query("select p.id from Partner p where p.status <> :excludedStatus order by p.id")
    List<UUID> findIdsByStatusNot(@Param("excludedStatus") PartnerStatus excludedStatus);

    long countByStatusNot(PartnerStatus excludedStatus);
}
