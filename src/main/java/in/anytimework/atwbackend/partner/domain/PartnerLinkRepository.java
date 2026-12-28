package in.anytimework.atwbackend.partner.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The queries both link tables need, written once. {@code #{#entityName}} is replaced by Spring Data with the
 * concrete entity ({@code PartnerCompanyLink} or {@code PartnerWorkerLink}), so each sub-interface gets its own
 * copy of every query. {@link NoRepositoryBean} stops Spring from trying to create a bean for this generic one.
 */
@NoRepositoryBean
public interface PartnerLinkRepository<T extends PartnerLink> extends JpaRepository<T, UUID> {

    /** The link with a row lock held until the transaction ends - two transfers of one link run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from #{#entityName} l where l.id = :id")
    Optional<T> findByIdForUpdate(@Param("id") UUID id);

    Page<T> findByPartnerId(UUID partnerId, Pageable pageable);

    Page<T> findByPartnerIdAndEffectiveToIsNull(UUID partnerId, Pageable pageable);

    Page<T> findByPartnerIdAndEffectiveToIsNotNull(UUID partnerId, Pageable pageable);

    /** Served by the partial index {@code idx_*_partner_current}. */
    long countByPartnerIdAndEffectiveToIsNull(UUID partnerId);

    /** Ids of the partner's current links, in a fixed order (so bulk runs lock them in the same order). */
    @Query("select l.id from #{#entityName} l where l.partnerId = :partnerId and l.effectiveTo is null order by l.id")
    List<UUID> findCurrentIdsByPartnerId(@Param("partnerId") UUID partnerId);

    /** Current links per partner for a whole list page - one grouped query, never one per row. */
    @Query("select l.partnerId as partnerId, count(l) as linkCount from #{#entityName} l "
            + "where l.partnerId in :partnerIds and l.effectiveTo is null group by l.partnerId")
    List<PartnerLinkCount> countCurrentByPartnerIds(@Param("partnerIds") Collection<UUID> partnerIds);
}
