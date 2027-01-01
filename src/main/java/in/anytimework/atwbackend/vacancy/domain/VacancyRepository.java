package in.anytimework.atwbackend.vacancy.domain;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VacancyRepository extends JpaRepository<Vacancy, UUID>, JpaSpecificationExecutor<Vacancy> {

    /**
     * Locks the row for update before re-validating the field-locking tiers against fresh state -
     * every mutating service method (update, publish) must read through this, not plain
     * {@code findById}, so two concurrent updates (or an update racing a publish) can never both
     * validate against the same stale snapshot. Same pattern as
     * {@code DesignationRepository#findByIdForUpdate}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vacancy v where v.id = :id")
    Optional<Vacancy> findByIdForUpdate(@Param("id") UUID id);

    /**
     * The vacancies the nightly expiry looks at (plan §18 BC-5): every published vacancy whose end date is before
     * {@code today}, and every cancelled one whose end date is before {@code today} that still has an active booking (a
     * cancel keeps the started day, and its bookings end once that day is over). Whether each one's last check-out has
     * closed is checked per vacancy, under its row lock. Oldest end date first; unpaged: a background job's list.
     * The published part reads {@code idx_vacancy_published_end_date} (V102).
     */
    @Query(value = """
            SELECT v.id
            FROM vacancy v
            WHERE v.end_date < :today
              AND (v.status = 'PUBLISHED'
                   OR (v.status = 'CANCELLED'
                       AND EXISTS (SELECT 1 FROM vacancy_application a
                                   WHERE a.vacancy_id = v.id AND a.status = 'ACCEPTED'
                                     AND a.assignment_ended_at IS NULL)))
            ORDER BY v.end_date, v.id
            """, nativeQuery = true)
    List<UUID> findIdsToExpire(@Param("today") LocalDate today);

    /**
     * The published vacancies that allow overtime and end on or after {@code date}, by code: backs payroll's
     * {@code PublishedOvertimeVacancyLookup} (the Payroll Settings change warning, payroll redesign step 1h-4).
     */
    @Query("select v.id as id, v.vacancyCode as vacancyCode, v.shiftStartTime as shiftStartTime, "
            + "v.shiftEndTime as shiftEndTime from Vacancy v "
            + "where v.status = in.anytimework.atwbackend.vacancy.domain.VacancyStatus.PUBLISHED "
            + "and v.overtimeAllowed = true and v.endDate >= :date order by v.vacancyCode asc")
    List<OvertimeVacancyRow> findPublishedWithOvertimeEndingOnOrAfter(@Param("date") LocalDate date);

    /** One row of {@link #findPublishedWithOvertimeEndingOnOrAfter}. */
    interface OvertimeVacancyRow {
        UUID getId();

        String getVacancyCode();

        LocalTime getShiftStartTime();

        LocalTime getShiftEndTime();
    }

    /**
     * Every published vacancy that ends on or after {@code date}, by code, as plain values (no entity loaded): backs
     * payroll's {@code RunningVacancyLookup} (the change impact previews and change notices, payroll redesign step 2d).
     */
    @Query("select v.id as id, v.vacancyCode as vacancyCode, v.companyId as companyId, "
            + "v.companyAddressId as companyAddressId, v.designationId as designationId, "
            + "v.vacancyType as vacancyType, v.startDate as startDate, v.endDate as endDate, "
            + "v.shiftStartTime as shiftStartTime, v.shiftEndTime as shiftEndTime from Vacancy v "
            + "where v.status = in.anytimework.atwbackend.vacancy.domain.VacancyStatus.PUBLISHED "
            + "and v.endDate >= :date order by v.vacancyCode asc")
    List<RunningVacancyRow> findPublishedEndingOnOrAfter(@Param("date") LocalDate date);

    /**
     * {@link #findPublishedEndingOnOrAfter} narrowed to one company's vacancies, by code: backs payroll's
     * {@code RunningVacancyLookup#findPublishedRunningOfCompany} (payroll redesign step 2f: the vacancies a company
     * festival covers on its date).
     */
    @Query("select v.id as id, v.vacancyCode as vacancyCode, v.companyId as companyId, "
            + "v.companyAddressId as companyAddressId, v.designationId as designationId, "
            + "v.vacancyType as vacancyType, v.startDate as startDate, v.endDate as endDate, "
            + "v.shiftStartTime as shiftStartTime, v.shiftEndTime as shiftEndTime from Vacancy v "
            + "where v.companyId = :companyId "
            + "and v.status = in.anytimework.atwbackend.vacancy.domain.VacancyStatus.PUBLISHED "
            + "and v.endDate >= :date order by v.vacancyCode asc")
    List<RunningVacancyRow> findPublishedEndingOnOrAfterByCompanyId(@Param("companyId") UUID companyId,
                                                                    @Param("date") LocalDate date);

    /**
     * {@link #findPublishedEndingOnOrAfter} narrowed to the vacancies among {@code ids}, by code: backs payroll's
     * {@code RunningVacancyLookup#findRunning} (payroll redesign step 2e: the vacancies a pay terms move or lock break
     * can still change on its date). An id that matches no published vacancy ending on or after {@code date} is left
     * out. The caller keeps each IN list to at most 1,000 ids.
     */
    @Query("select v.id as id, v.vacancyCode as vacancyCode, v.companyId as companyId, "
            + "v.companyAddressId as companyAddressId, v.designationId as designationId, "
            + "v.vacancyType as vacancyType, v.startDate as startDate, v.endDate as endDate, "
            + "v.shiftStartTime as shiftStartTime, v.shiftEndTime as shiftEndTime from Vacancy v "
            + "where v.id in :ids "
            + "and v.status = in.anytimework.atwbackend.vacancy.domain.VacancyStatus.PUBLISHED "
            + "and v.endDate >= :date order by v.vacancyCode asc")
    List<RunningVacancyRow> findPublishedEndingOnOrAfterByIdIn(@Param("ids") Collection<UUID> ids,
                                                               @Param("date") LocalDate date);

    /** One row of {@link #findPublishedEndingOnOrAfter} and {@link #findPublishedEndingOnOrAfterByIdIn}. */
    interface RunningVacancyRow {
        UUID getId();

        String getVacancyCode();

        UUID getCompanyId();

        UUID getCompanyAddressId();

        UUID getDesignationId();

        VacancyType getVacancyType();

        LocalDate getStartDate();

        LocalDate getEndDate();

        LocalTime getShiftStartTime();

        LocalTime getShiftEndTime();
    }

    /** Atomic, gap-tolerant source for the human-facing vacancy_code - see CompanyService.generateCompanyCode's identical pattern. */
    @Query(value = "SELECT nextval('vacancy_code_seq')", nativeQuery = true)
    long nextVacancyCodeSequenceValue();
}
