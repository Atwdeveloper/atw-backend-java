package in.anytimework.atwbackend.vacancy.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface VacancyStatusHistoryRepository extends JpaRepository<VacancyStatusHistory, UUID> {

    Page<VacancyStatusHistory> findByVacancyIdOrderByCreatedAtDesc(UUID vacancyId, Pageable pageable);
}
