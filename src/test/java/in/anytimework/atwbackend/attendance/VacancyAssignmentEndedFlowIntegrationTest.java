package in.anytimework.atwbackend.attendance;

import in.anytimework.atwbackend.attendance.domain.ApprovalStatus;
import in.anytimework.atwbackend.attendance.domain.ApprovalSubject;
import in.anytimework.atwbackend.attendance.domain.Attendance;
import in.anytimework.atwbackend.attendance.domain.AttendanceApproval;
import in.anytimework.atwbackend.attendance.domain.AttendanceApprovalRepository;
import in.anytimework.atwbackend.attendance.domain.AttendanceRepository;
import in.anytimework.atwbackend.company.api.admin.AdminCompanyController;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyAddressRequest;
import in.anytimework.atwbackend.company.api.admin.dto.CompanyResponse;
import in.anytimework.atwbackend.company.api.admin.dto.CreateCompanyRequest;
import in.anytimework.atwbackend.company.api.admin.dto.UpdateCompanyStatusRequest;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.document.FileStorageTestConfig;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.kyc.application.WorkerIntakeService;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarOtpChallengeDto;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarVerificationResultDto;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateDesignationRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateIndustryRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateMinimumWageRateRequest;
import in.anytimework.atwbackend.masterdata.api.admin.dto.CreateSkillCategoryRequest;
import in.anytimework.atwbackend.masterdata.application.DesignationService;
import in.anytimework.atwbackend.masterdata.application.IndustryService;
import in.anytimework.atwbackend.masterdata.application.MinimumWageRateService;
import in.anytimework.atwbackend.masterdata.application.SkillCategoryService;
import in.anytimework.atwbackend.masterdata.application.lookup.GeographyLookupService;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyApplicationController;
import in.anytimework.atwbackend.vacancy.api.admin.AdminVacancyController;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.DirectAssignWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.RemoveWorkerRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyApplicationResponse;
import in.anytimework.atwbackend.vacancy.api.admin.dto.VacancyResponse;
import in.anytimework.atwbackend.vacancy.application.lookup.VacancyAssignmentEndedEvent;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WorkerRemovalReason;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import in.anytimework.atwbackend.worker.domain.WorkerStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * End to end (the real Spring context, real Postgres, Spring Modulith's real event publication registry), plan §18
 * AO-Q3: an assignment that ends while the worker is checked in takes no more check-outs, so the open day is flagged as
 * a forgotten check-out. The ending commits a {@code VacancyAssignmentEndedEvent} with it (the transactional outbox,
 * the {@code event_publication} table); after the commit, {@code VacancyAssignmentEndedListener} flags the
 * assignment's open day in its own transaction, pre-filled at the day's limit - here the moment the company removed the
 * worker, an hour into the shift, not the shift end - with a pending FORGOTTEN_CHECKOUT decision for an approver. The
 * rules themselves (each ending's limit, the floor at the check-in, a repeated event) are unit-tested in
 * {@code AttendanceServiceTest}, and the listener's own behaviour in {@code VacancyAssignmentEndedListenerTest}.
 *
 * <p>Runs on the real clock, at any time of day: the shift is placed around the time the test runs, like
 * {@code AdminAttendanceApprovalControllerIntegrationTest}'s forgotten check-out tests. The open day is seeded with
 * plain SQL, since no check-in can be made in the test profile (no face to match - see
 * {@code AdminAttendanceControllerIntegrationTest}). Afterwards the test deletes only its own rows: the day (its
 * decision goes with it) and the event's publications, once the listeners are done with them. The rest of the fixture
 * stays, like every other integration test's (the assignment's exit marker too: since payroll redesign step 1i the
 * same event also releases the Salary worker's pay, see {@code ExitReleaseIntegrationTest}).</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(FileStorageTestConfig.class)
class VacancyAssignmentEndedFlowIntegrationTest {

    private static final String FIXED_DEV_OTP = "123456";
    /** The shift is nine hours long, like 09:00-18:00. */
    private static final int SHIFT_HOURS = 9;

    @Autowired
    private AttendanceRepository attendanceRepository;
    @Autowired
    private AttendanceApprovalRepository approvalRepository;
    @Autowired
    private AdminVacancyApplicationController vacancyApplicationController;
    @Autowired
    private AdminVacancyController vacancyController;
    @Autowired
    private AdminCompanyController companyController;
    @Autowired
    private IndustryService industryService;
    @Autowired
    private DesignationService designationService;
    @Autowired
    private SkillCategoryService skillCategoryService;
    @Autowired
    private MinimumWageRateService minimumWageRateService;
    @Autowired
    private GeographyLookupService geography;
    @Autowired
    private WorkerService workerService;
    @Autowired
    private WorkerIntakeService intakeService;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;

    /** The assignment the test ends: its attendance and its event's publication are deleted after the test. */
    private UUID endedAssignmentId;

    private static String unique() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static String uniqueMobile() {
        return "9" + String.valueOf(System.nanoTime()).substring(0, 9);
    }

    private static String uniqueAadhaar() {
        return String.valueOf(100000000000L + Math.abs(UUID.randomUUID().getMostSignificantBits() % 899999999999L));
    }

    /** Copied from {@code AdminVacancyApplicationAuthorizationIntegrationTest.actingAs} - see that class's own Javadoc. */
    private <T> T actingAs(UUID adminId, Supplier<T> action) {
        AdminUser admin = adminUsers.findById(adminId).orElseThrow();
        List<String> authorityCodes = admin.isSuperAdmin() ? List.of("SUPER_ADMIN") : adminUsers.findPermissionCodes(adminId);
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", adminId.toString())
                .claim("super_admin", admin.isSuperAdmin())
                .claim("authorities", authorityCodes)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        Authentication authentication = jwtAuthenticationConverter.convert(jwt);
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private UUID createSuperAdminActor() {
        AdminUser superAdmin = adminUsers.save(new AdminUser("assignment-ended-it-actor-" + unique(),
                "assignment-ended-it-actor-" + unique() + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false));
        return superAdmin.getId();
    }

    // ---- fixture: a real ACCEPTED vacancy_application -----------------------------------------------

    private record AssignmentFixture(UUID vacancyId, UUID vacancyApplicationId, UUID workerId) {
    }

    /**
     * A published SALARY vacancy starting today with one ACTIVE worker directly assigned - the same fixture as
     * {@code AdminAttendanceControllerIntegrationTest}'s. Transport safety is confirmed because a shift placed around
     * the time the test runs may be a night shift, which publish refuses without it.
     */
    private AssignmentFixture anAssignmentFixture(UUID actor, LocalTime shiftStart, LocalTime shiftEnd, DayOfWeek weekOff) {
        return actingAs(actor, () -> {
            UUID industryId = industryService.create(new CreateIndustryRequest("Assignment Ended IT Industry " + unique())).id();
            UUID skillCategoryId = skillCategoryService.create(new CreateSkillCategoryRequest("Assignment Ended IT Category " + unique())).id();
            UUID designationId = designationService.create(new CreateDesignationRequest("Assignment Ended IT Designation " + unique(),
                    Set.of(industryId), industryId, skillCategoryId)).id();
            var stateCity = geography.listStates().stream()
                    .filter(s -> !geography.listCities(s.id()).isEmpty())
                    .findFirst().orElseThrow(() -> new IllegalStateException("Need a seeded state with at least one city"));
            UUID cityId = geography.listCities(stateCity.id()).get(0).id();
            minimumWageRateService.create(new CreateMinimumWageRateRequest(stateCity.id(), skillCategoryId,
                    new BigDecimal("650.00"), LocalDate.of(2020, 1, 1)));

            CompanyAddressRequest address = new CompanyAddressRequest(CompanyAddressType.REGISTERED_OFFICE, true,
                    "1 Assignment Ended IT Street", null, stateCity.id(), cityId, "302001");
            CompanyResponse company = companyController.create(new CreateCompanyRequest("Assignment Ended IT Co " + unique(),
                    industryId, null, null, List.of(address), "Owner " + unique(), "owner-" + unique() + "@example.com", null)).data();
            companyController.updateStatus(company.id(), new UpdateCompanyStatusRequest(CompanyStatus.ACTIVE, null));
            UUID addressId = company.addresses().get(0).id();

            LocalDate startDate = LocalDate.now(clock);
            CreateVacancyRequest createRequest = new CreateVacancyRequest(company.id(), addressId, designationId,
                    VacancyType.SALARY, 5, new BigDecimal("20000.00"), startDate, startDate.plusMonths(6),
                    shiftStart, shiftEnd, 30, true, true, Set.of(weekOff), false, List.of(), true, null, null, false, true, null);
            VacancyResponse draft = vacancyController.create(createRequest).data();
            VacancyResponse published = vacancyController.publish(draft.id()).data();

            AadhaarOtpChallengeDto challenge = intakeService.sendAadhaarOtp(uniqueAadhaar(), true, UUID.randomUUID().toString());
            AadhaarVerificationResultDto result = intakeService.verifyAadhaarOtp(challenge.verificationId(), FIXED_DEV_OTP);
            WorkerResponse worker = workerService.create(new CreateWorkerRequest("Assignment Ended IT", null, "Worker " + unique(), null,
                    Gender.MALE, null, uniqueMobile(), null, null, null, Set.of(designationId), designationId, Set.of(),
                    result.verificationId()));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(workerService.get(worker.id()).status()).isEqualTo(WorkerStatus.ACTIVE));

            VacancyApplicationResponse application = vacancyApplicationController
                    .directAssign(published.id(), new DirectAssignWorkerRequest(worker.id())).data();
            return new AssignmentFixture(published.id(), application.id(), worker.id());
        });
    }

    /**
     * How many publications of the ended event of this assignment are completed ({@code true}), or not yet: one per
     * listener (this open-day flagging, and the Salary pay's release at exit, payroll redesign step 1i).
     */
    private int publications(UUID vacancyApplicationId, boolean completed) {
        return jdbc.queryForObject("SELECT count(*) FROM event_publication WHERE event_type = ? "
                        + "AND serialized_event LIKE ? AND (completion_date IS NOT NULL) = ?",
                Integer.class, VacancyAssignmentEndedEvent.class.getName(), "%" + vacancyApplicationId + "%", completed);
    }

    @AfterEach
    void deleteThisTestsRows() {
        if (endedAssignmentId == null) {
            return;
        }
        try {
            // The listeners finish with this test's event first, so they never work on rows being deleted.
            await().atMost(Duration.ofSeconds(10)).until(() -> publications(endedAssignmentId, false) == 0);
            // And the day-credit listener with any day of this assignment made final (plan §18 AP-4). The flagged day
            // waits for its decision, so it is never final here and nothing is credited, but a change that left a day
            // final would be credited after the commit, asynchronously.
            CreditPublications.awaitAttempted(jdbc, endedAssignmentId);
        } finally {
            // The day's decisions and edits go with it (ON DELETE CASCADE).
            jdbc.update("DELETE FROM attendance WHERE vacancy_application_id = ?", endedAssignmentId);
            jdbc.update("DELETE FROM event_publication WHERE event_type = ? AND serialized_event LIKE ?",
                    VacancyAssignmentEndedEvent.class.getName(), "%" + endedAssignmentId + "%");
        }
    }

    // =================================================================================================

    @Test
    void removingTheWorkerMidShift_flagsTheOpenDayAsAForgottenCheckOut_atTheRemoval() {
        UUID actor = createSuperAdminActor();
        // A 9-hour shift that started an hour ago (India time, to the minute): going on now, at any time of day. Its
        // date is the day it started, also when it crosses midnight; the week-off is never that day.
        ZonedDateTime shiftStart = ZonedDateTime.now(clock).minusHours(1).truncatedTo(ChronoUnit.MINUTES);
        ZonedDateTime shiftEnd = shiftStart.plusHours(SHIFT_HOURS);
        LocalDate shiftDate = shiftStart.toLocalDate();
        AssignmentFixture fixture = anAssignmentFixture(actor, shiftStart.toLocalTime(), shiftEnd.toLocalTime(),
                shiftDate.plusDays(3).getDayOfWeek());
        endedAssignmentId = fixture.vacancyApplicationId();
        // The worker checked in at the start of that shift and is still checked in.
        UUID dayId = UUID.randomUUID();
        jdbc.update("INSERT INTO attendance (id, vacancy_application_id, attendance_date, status, entry_method, "
                        + "check_in_at, check_in_face_verified, check_in_face_score) "
                        + "VALUES (?, ?, ?, 'PRESENT', 'ONLINE_PUNCH', ?, TRUE, 0.9)",
                dayId, fixture.vacancyApplicationId(), shiftDate, shiftStart.toOffsetDateTime());

        actingAs(actor, () -> vacancyApplicationController.removeWorker(fixture.vacancyId(),
                new RemoveWorkerRequest(fixture.workerId(), WorkerRemovalReason.OTHER, null, true)));

        // The company removed the worker about an hour into the shift, so the day's limit is the removal, not the shift
        // end: the moment the assignment ended, as the assignment recorded it.
        Instant endedAt = jdbc.queryForObject("SELECT assignment_ended_at FROM vacancy_application WHERE id = ?",
                OffsetDateTime.class, fixture.vacancyApplicationId()).toInstant();
        assertThat(endedAt).isAfter(shiftStart.toInstant()).isBefore(shiftEnd.toInstant());
        // The listener runs after the removal commits, asynchronously, in its own transaction: wait for it. Read back
        // fresh from the database (this test has no transaction, so every repository call reads what is committed).
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            Attendance day = attendanceRepository.findById(dayId).orElseThrow();
            assertThat(day.getCheckOutAt()).isEqualTo(endedAt);
            assertThat(day.isCheckOutPrefilled()).isTrue();
            assertThat(day.getOvertimeMinutes()).isNull();
        });
        // Flagged in the same transaction as the check-out: one pending decision, asked for by the system.
        AttendanceApproval decision = approvalRepository
                .findByAttendanceIdAndSubjectAndSupersededAtIsNull(dayId, ApprovalSubject.FORGOTTEN_CHECKOUT)
                .orElseThrow();
        assertThat(decision.getStatus()).isEqualTo(ApprovalStatus.PENDING);
        assertThat(decision.getRequestedByAdminId()).isNull();
        assertThat(approvalRepository.findByAttendanceIdOrderByCreatedAtAsc(dayId)).hasSize(1);
        // Both listeners' publications are marked completed (this flagging, and the release of the Salary pay at the
        // exit), so a restart doesn't deliver the event again.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(publications(fixture.vacancyApplicationId(), true)).isEqualTo(2));
        assertThat(publications(fixture.vacancyApplicationId(), false)).isZero();
    }
}
