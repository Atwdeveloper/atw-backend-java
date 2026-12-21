package in.anytimework.atwbackend.payroll.statutory.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface StatutoryCategoryVersionRepository extends JpaRepository<StatutoryCategoryVersion, UUID> {

    /** Every live version of every category (a few dozen rows at most): one query for the whole list screen. */
    List<StatutoryCategoryVersion> findByStatus(StatutoryVersionStatus status);

    /** One category's full history, newest first, cancelled versions included. */
    List<StatutoryCategoryVersion> findByStatutoryCategoryIdOrderByEffectiveFromDescCreatedAtDesc(UUID statutoryCategoryId);
}
