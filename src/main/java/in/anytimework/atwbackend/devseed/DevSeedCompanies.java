package in.anytimework.atwbackend.devseed;

import in.anytimework.atwbackend.attendance.domain.ApprovalMode;
import in.anytimework.atwbackend.attendance.domain.AttendanceSetting;
import in.anytimework.atwbackend.attendance.domain.AttendanceSettingRepository;
import in.anytimework.atwbackend.company.application.CompanyAddressInput;
import in.anytimework.atwbackend.company.application.CompanyService;
import in.anytimework.atwbackend.company.application.CompanyView;
import in.anytimework.atwbackend.company.application.CreateCompanyCommand;
import in.anytimework.atwbackend.company.domain.CompanyAddressType;
import in.anytimework.atwbackend.company.domain.CompanyStatus;
import in.anytimework.atwbackend.kyc.application.WorkerIntakeService;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarOtpChallengeDto;
import in.anytimework.atwbackend.kyc.application.dto.AadhaarVerificationResultDto;
import in.anytimework.atwbackend.worker.api.admin.dto.CreateWorkerRequest;
import in.anytimework.atwbackend.worker.api.admin.dto.WorkerResponse;
import in.anytimework.atwbackend.worker.application.WorkerService;
import in.anytimework.atwbackend.worker.domain.Gender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Dev-seed phase 2: 4 tenant companies (one address each, all in the same seeded state/city for
 * simplicity) and 14 workers, covering every scenario the later vacancy/attendance/payroll phases need.
 *
 * <p><strong>Every worker is created via a real Aadhaar e-KYC verification</strong> (a distinct dummy
 * Aadhaar number + client IP per worker, fixed dev OTP "123456"), not the plain manual-entry
 * constructor. This is required, not cosmetic: {@code VacancyApplicationService.directAssign} refuses
 * any worker whose status isn't ACTIVE, and the ONLY path to ACTIVE is completing KYC (confirmed
 * directly in {@code WorkerService.applyStatusChange}'s own guard - ACTIVE is unreachable via any admin
 * status-update endpoint). {@code StubAadhaarKycAdapter} returns identical canned name/DOB/address for
 * every call, but that canned payload never reaches the worker's own profile fields - {@code
 * WorkerService.create} builds the {@code Worker} entity from this class's OWN distinct
 * firstName/lastName/etc. request fields regardless of {@code aadhaarVerificationId}; the canned details
 * are consumed only internally, to produce a genuine KYC-VERIFIED record. See {@link #createWorker} for
 * why {@code activateAfterKycVerified} is also called explicitly rather than left to the event listener.
 */
@Component
public class DevSeedCompanies {

    private static final Logger log = LoggerFactory.getLogger(DevSeedCompanies.class);

    private final CompanyService companyService;
    private final WorkerService workerService;
    private final WorkerIntakeService workerIntakeService;
    private final AttendanceSettingRepository attendanceSettings;
    private int aadhaarSeq = 0;

    public DevSeedCompanies(CompanyService companyService, WorkerService workerService,
                            WorkerIntakeService workerIntakeService, AttendanceSettingRepository attendanceSettings) {
        this.companyService = companyService;
        this.workerService = workerService;
        this.workerIntakeService = workerIntakeService;
        this.attendanceSettings = attendanceSettings;
    }

    public void seed(SeedContext ctx) {
        seedCompanies(ctx);
        seedAttendanceSettingOverride(ctx);
        seedWorkers(ctx);
        log.info("[dev-seed] {} companies and {} workers ready", ctx.companies.size(), ctx.workers.size());
    }

    private void seedCompanies(SeedContext ctx) {
        createCompany(ctx, "blueoak", "BlueOak Facility Services Pvt Ltd", "facility",
                "Rajesh Oak", "owner.blueoak@example.com", "9810000001");
        createCompany(ctx, "shreeram", "Shree Ram Construction Co.", "construction",
                "Prakash Sharma", "owner.shreeram@example.com", "9810000002");
        createCompany(ctx, "apex", "Apex Manufacturing Ltd", "manufacturing",
                "Neeta Apex", "owner.apex@example.com", "9810000003");
        createCompany(ctx, "metro", "Metro Logistics Pvt Ltd", "logistics",
                "Faisal Khan", "owner.metro@example.com", "9810000004");
    }

    private void createCompany(SeedContext ctx, String key, String name, String industryKey,
                               String ownerName, String ownerEmail, String ownerPhone) {
        CompanyAddressInput address = new CompanyAddressInput(CompanyAddressType.REGISTERED_OFFICE, true,
                name + " Office", "Industrial Area", ctx.stateId, ctx.cityId, "122001");
        CreateCompanyCommand command = new CreateCompanyCommand(name, ctx.industries.get(industryKey),
                null, null, List.of(address), ownerName, ownerEmail, ownerPhone);
        CompanyView created = companyService.create(command);
        companyService.updateStatus(created.id(), CompanyStatus.ACTIVE, "Dev seed: activated for testing");
        ctx.companies.put(key, created.id());
        ctx.companyAddresses.put(key, created.addresses().get(0).id());
    }

    /**
     * BlueOak gets an explicit MANUAL-mode override (late arrival and overtime; normal days and week-off work stay
     * AUTO) so its late punches and overtime realistically wait in the approvals queue. {@code AttendanceSettingService.update} always schedules changes for
     * "tomorrow" (by design - see its own Javadoc), which cannot reach back to cover attendance dated
     * months ago; constructing+saving the entity directly (same constructor the service itself calls) with
     * an effectiveFrom before every seeded attendance date is the only way to make an override apply
     * across the whole seeded history. This is simple, side-effect-free reference config - no business
     * invariant is being bypassed by writing it directly, unlike the headcount/assignment bookkeeping in
     * {@link DevSeedVacancies}.
     */
    private void seedAttendanceSettingOverride(SeedContext ctx) {
        AttendanceSetting setting = new AttendanceSetting(ctx.companies.get("blueoak"), 15,
                ApprovalMode.MANUAL, ApprovalMode.MANUAL, ApprovalMode.AUTO, ApprovalMode.AUTO, LocalDate.of(2026, 1, 1));
        attendanceSettings.save(setting);
        log.info("[dev-seed] BlueOak attendance setting: 15 min grace, MANUAL late-arrival + overtime approval");
    }

    private void seedWorkers(SeedContext ctx) {
        createWorker(ctx, "security_guard_a", "Ramesh", null, "Kumar", "S/O: Mahesh Kumar", Gender.MALE,
                LocalDate.of(1990, 4, 12), "9820000001", "ramesh.kumar@example.com", "security_guard");
        createWorker(ctx, "security_guard_b", "Suresh", null, "Yadav", "S/O: Gopal Yadav", Gender.MALE,
                LocalDate.of(1988, 7, 2), "9820000002", "suresh.yadav@example.com", "security_guard");
        createWorker(ctx, "security_guard_c", "Vijay", null, "Singh", "S/O: Harpal Singh", Gender.MALE,
                LocalDate.of(1985, 11, 23), "9820000003", "vijay.singh@example.com", "security_guard");
        createWorker(ctx, "security_guard_d", "Anil", null, "Chauhan", "S/O: Ram Chauhan", Gender.MALE,
                LocalDate.of(1994, 2, 9), "9820000004", "anil.chauhan@example.com", "security_guard");
        createWorker(ctx, "housekeeping_a", "Sunita", null, "Devi", "D/O: Ram Lal", Gender.FEMALE,
                LocalDate.of(1992, 6, 18), "9820000005", "sunita.devi@example.com", "housekeeping");
        createWorker(ctx, "housekeeping_b", "Pooja", null, "Sharma", "D/O: Mohan Sharma", Gender.FEMALE,
                LocalDate.of(1996, 1, 30), "9820000006", "pooja.sharma@example.com", "housekeeping");
        createWorker(ctx, "mason_a", "Rakesh", null, "Mehta", "S/O: Bhagwan Mehta", Gender.MALE,
                LocalDate.of(1987, 9, 5), "9820000007", "rakesh.mehta@example.com", "mason_labourer");
        createWorker(ctx, "mason_b", "Deepak", null, "Verma", "S/O: Suresh Verma", Gender.MALE,
                LocalDate.of(1991, 3, 14), "9820000008", "deepak.verma@example.com", "mason_labourer");
        createWorker(ctx, "site_supervisor", "Manoj", null, "Tiwari", "S/O: Ram Tiwari", Gender.MALE,
                LocalDate.of(1982, 12, 1), "9820000009", "manoj.tiwari@example.com", "site_supervisor");
        createWorker(ctx, "machine_operator_a", "Ajay", null, "Nair", "S/O: Krishnan Nair", Gender.MALE,
                LocalDate.of(1993, 5, 27), "9820000010", "ajay.nair@example.com", "machine_operator");
        createWorker(ctx, "machine_operator_b", "Sanjay", null, "Gupta", "S/O: Om Gupta", Gender.MALE,
                LocalDate.of(1990, 8, 19), "9820000011", "sanjay.gupta@example.com", "machine_operator");
        createWorker(ctx, "warehouse_packer", "Mohan", null, "Lal", "S/O: Shyam Lal", Gender.MALE,
                LocalDate.of(1995, 10, 8), "9820000012", "mohan.lal@example.com", "warehouse_packer");
        createWorker(ctx, "loader_a", "Rajesh", null, "Pawar", "S/O: Dinesh Pawar", Gender.MALE,
                LocalDate.of(1989, 4, 22), "9820000013", "rajesh.pawar@example.com", "loader");
        createWorker(ctx, "loader_b", "Vikram", null, "Rathi", "S/O: Ashok Rathi", Gender.MALE,
                LocalDate.of(1992, 7, 16), "9820000014", "vikram.rathi@example.com", "loader");
    }

    /**
     * {@code activateAfterKycVerified} is called explicitly, synchronously, right here - deliberately
     * not left to {@code WorkerKycEventListener} alone. That listener is an
     * {@code @ApplicationModuleListener} (runs asynchronously after the publishing transaction commits,
     * by its own Javadoc's explicit description), so relying on it alone would race the very next
     * seeding phase's {@code directAssign} calls with no ordering guarantee. Calling the same real,
     * idempotent service method directly here removes that race while still going through sanctioned
     * business logic, not a raw status write.
     */
    private void createWorker(SeedContext ctx, String key, String firstName, String middleName, String lastName,
                              String fatherName, Gender gender, LocalDate dob, String mobile, String email,
                              String designationKey) {
        UUID designationId = ctx.designations.get(designationKey);
        UUID aadhaarVerificationId = verifyDummyAadhaar();
        CreateWorkerRequest request = new CreateWorkerRequest(firstName, middleName, lastName, fatherName, gender,
                dob, mobile, email, null, null, Set.of(designationId), designationId, Set.of(), aadhaarVerificationId);
        WorkerResponse response = workerService.create(request);
        workerService.activateAfterKycVerified(response.id());
        ctx.workers.put(key, response.id());
    }

    /** A distinct dummy Aadhaar number + client IP per call - see {@code WorkerIntakeService.sendAadhaarOtp}'s
     * own per-number AND per-IP rate limits, which a shared IP across 14 calls would otherwise trip. */
    private UUID verifyDummyAadhaar() {
        aadhaarSeq++;
        String dummyAadhaarNumber = String.format("999900%06d", aadhaarSeq);
        String clientIp = "10.0.0." + aadhaarSeq;
        AadhaarOtpChallengeDto challenge = workerIntakeService.sendAadhaarOtp(dummyAadhaarNumber, true, clientIp);
        AadhaarVerificationResultDto result = workerIntakeService.verifyAadhaarOtp(challenge.verificationId(), "123456");
        return result.verificationId();
    }
}
