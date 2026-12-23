package in.anytimework.atwbackend.payroll.paystructure.application;

import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.payroll.engine.BenefitPayout;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.AdminPayStructureController;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureActivateRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureRevisionRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureSummaryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureTryResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.PayStructureVersionResponse;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.TryPayStructureRequest;
import in.anytimework.atwbackend.payroll.paystructure.api.admin.dto.UpdatePayComponentRequest;
import in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayEvent;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategory;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureStatutoryCategoryRepository;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType;
import in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureVersionState;
import in.anytimework.atwbackend.payroll.statutory.application.CreateStatutoryCategoryCommand;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryProposal;
import in.anytimework.atwbackend.payroll.statutory.application.StatutoryService;
import in.anytimework.atwbackend.payroll.statutory.application.StatutorySnapshot;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSetting;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingKey;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingRepository;
import in.anytimework.atwbackend.payroll.settings.domain.PayrollSettingStatus;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.ApplicationException;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.BASIC_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.FESTIVAL_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.NIGHT_ALLOWANCE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.OVERTIME_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.STATUTORY_BONUS;
import static in.anytimework.atwbackend.payroll.paystructure.domain.ComponentKind.WEEK_OFF_WORK_PAY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.DAILY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.HOURLY;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.PIECE_RATE;
import static in.anytimework.atwbackend.payroll.paystructure.domain.PayStructureType.SALARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Try it (#16, design §8.4) through the real, Spring-proxied controller against the V68 law, the V69 seeds and the
 * seeded payroll settings in {@code atw_test}. The expected values are the engine's goldens
 * ({@code PayCalculatorTest}, 6 decimals): the database holds the same law and settings as the engine fixtures, so
 * any difference here means the service fed the engine something else (defaults, law, settings or company values).
 * {@code @Transactional}: every test rolls back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PayStructureTryIntegrationTest {

    private static final String SETUP_VIEW = "payroll.setup_view";

    @Autowired
    private AdminPayStructureController controller;
    @Autowired
    private PayStructureRepository structures;
    @Autowired
    private PayStructureStatutoryCategoryRepository switchRows;
    @Autowired
    private StatutoryService statutoryService;
    @Autowired
    private PayrollSettingRepository settingRows;
    @Autowired
    private AdminUserRepository adminUsers;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JwtAuthenticationConverter jwtAuthenticationConverter;
    @Autowired
    private Clock clock;

    private UUID superAdmin;

    @BeforeEach
    void createSuperAdmin() {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        superAdmin = adminUsers.save(new AdminUser("pay-structure-try-" + unique,
                "pay-structure-try-" + unique + "@example.com", passwordEncoder.encode("Whatever@123"),
                "Setup Actor", null, true, false)).getId();
    }

    // ================================================================================================== helpers

    private <T> T actingAs(UUID adminId, boolean isSuperAdmin, List<String> authorities, Supplier<T> action) {
        Jwt jwt = Jwt.withTokenValue("test")
                .header("alg", "none")
                .claim("sub", adminId.toString())
                .claim("super_admin", isSuperAdmin)
                .claim("authorities", authorities)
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

    private <T> T asSuperAdmin(Supplier<T> action) {
        return actingAs(superAdmin, true, List.of("SUPER_ADMIN"), action);
    }

    /** Try it needs only the view permission, so the goldens run as a plain viewer. */
    private <T> T asViewer(Supplier<T> action) {
        return actingAs(UUID.randomUUID(), false, List.of(SETUP_VIEW), action);
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private PayStructureSummaryResponse structure(PayStructureType type) {
        return asSuperAdmin(() -> controller.list().data()).stream().filter(s -> s.vacancyType() == type).findFirst()
                .orElseThrow();
    }

    /** The version in force today (v1 of the seeds). */
    private UUID inForce(PayStructureType type) {
        return structure(type).inForce().versionId();
    }

    private PayStructureVersionResponse version(UUID structureId, UUID versionId) {
        return asSuperAdmin(() -> controller.version(structureId, versionId).data());
    }

    private long revision(UUID structureId) {
        return structures.findById(structureId).orElseThrow().revision();
    }

    private PayStructureVersionResponse start(UUID structureId) {
        long revision = revision(structureId);
        return asSuperAdmin(() -> controller.startDraft(structureId, new PayStructureRevisionRequest(revision)).data())
                .draft();
    }

    private PayStructureTryResponse tryIt(UUID versionId, Sample sample) {
        return asViewer(() -> controller.tryIt(versionId, sample.request()).data());
    }

    private <T extends ApplicationException> T refused(Class<T> type, UUID versionId, Sample sample) {
        return asViewer(() -> {
            T ex = catchThrowableOfType(type, () -> controller.tryIt(versionId, sample.request()));
            assertThat(ex).as("expected %s", type.getSimpleName()).isNotNull();
            return ex;
        });
    }

    private static void assertOneProblem(BusinessRuleException ex, String field, String message) {
        assertThat(ex).hasMessage(message);
        assertThat(ex.getFieldErrors()).containsExactly(new ApiError.FieldError(field, message));
        assertThat(ex.getStatus().value()).isEqualTo(422);
    }

    private static PayStructureVersionResponse.Component component(PayStructureVersionResponse v, ComponentKind kind) {
        return v.sections().stream().flatMap(s -> s.components().stream()).filter(c -> c.kind() == kind).findFirst()
                .orElseThrow();
    }

    /** Takes away the value in force today (only a test can: the API cancels future changes only). */
    private void retract(PayrollSettingKey key) {
        PayrollSetting row = settingRows.findFirstBySettingKeyAndStatusAndEffectiveFromLessThanEqualOrderByEffectiveFromDesc(
                key, PayrollSettingStatus.ACTIVE, today()).orElseThrow();
        row.cancel();
        settingRows.saveAndFlush(row);
    }

    /** Try it's sample, filled the way the screen fills it; every field starts empty (the service's defaults). */
    private static final class Sample {
        private BigDecimal payRate;
        private BigDecimal units;
        private BigDecimal minimumDailyWage = new BigDecimal("283");
        private BigDecimal hours;
        private Integer daysInMonth;
        private Integer workedShifts;
        private Integer workerAge;
        private BigDecimal employeePf;
        private final Map<UUID, BigDecimal> companyValues = new LinkedHashMap<>();
        private BigDecimal fee;
        private LocalDate asOf;

        static Sample rate(String payRate) {
            Sample s = new Sample();
            s.payRate = payRate == null ? null : new BigDecimal(payRate);
            return s;
        }

        Sample units(String value) {
            units = new BigDecimal(value);
            return this;
        }

        Sample minimumDailyWage(String value) {
            minimumDailyWage = value == null ? null : new BigDecimal(value);
            return this;
        }

        Sample hours(String value) {
            hours = new BigDecimal(value);
            return this;
        }

        Sample days(int value) {
            daysInMonth = value;
            return this;
        }

        Sample shifts(int value) {
            workedShifts = value;
            return this;
        }

        Sample age(int value) {
            workerAge = value;
            return this;
        }

        Sample pfSoFar(String value) {
            employeePf = new BigDecimal(value);
            return this;
        }

        Sample company(UUID componentId, String value) {
            companyValues.put(componentId, value == null ? null : new BigDecimal(value));
            return this;
        }

        Sample fee(String value) {
            fee = new BigDecimal(value);
            return this;
        }

        Sample asOf(LocalDate date) {
            asOf = date;
            return this;
        }

        TryPayStructureRequest request() {
            return new TryPayStructureRequest(payRate, units, minimumDailyWage, hours, daysInMonth, workedShifts,
                    workerAge, null, null, employeePf, companyValues, fee, asOf);
        }
    }

    // ---- compact views of a response, in the engine goldens' format (EngineFixtures) ---------------------------

    private static List<String> summary(PayStructureTryResponse r) {
        PayStructureTryResponse.Totals t = r.totals();
        return List.of(
                "earning " + s(r.earning()) + " · floor " + s(r.minimumWageFloor()) + " · topUp " + s(r.minWageTopUp())
                        + " · lowDay " + r.lowDay(),
                "total " + s(t.total()) + " · wages " + s(t.wages()) + " · addBack " + s(t.addBack()),
                "worker " + s(t.workerStatutory()) + " · company " + s(t.companyStatutory()) + " · fund " + s(t.fund())
                        + " · wallet " + s(t.wallet()),
                "companyCost " + s(t.companyCost()) + " · fee " + s(t.fee()) + " · beforeGst " + s(t.beforeGst())
                        + " · gst " + s(t.gst()) + " · grand " + s(t.grandTotal()) + " · overtime "
                        + (r.overtime() == null ? "none" : s(r.overtime().perHour())));
    }

    private static List<String> lines(PayStructureTryResponse r) {
        return r.lines().stream().map(l -> tag(l) + " " + l.name() + " " + s(l.amount()) + " | " + l.formulaText())
                .toList();
    }

    private static List<String> statutory(PayStructureTryResponse r) {
        Map<UUID, StringBuilder> byCategory = new LinkedHashMap<>();
        for (PayStructureTryResponse.StatutoryRow row : r.statutoryRows()) {
            StringBuilder text = byCategory.get(row.statutoryCategoryId());
            if (text == null) {
                text = new StringBuilder(row.categoryCode() + " base " + s(row.base()) + ": ");
                byCategory.put(row.statutoryCategoryId(), text);
            } else {
                text.append(", ");
            }
            text.append(row.name()).append(' ').append(s(row.amount()));
            if (row.note() != null) {
                text.append(" (").append(row.note()).append(')');
            }
        }
        return byCategory.values().stream().map(StringBuilder::toString).toList();
    }

    private static List<String> events(PayStructureTryResponse r) {
        return r.paidPerEvent().stream().map(e -> e.name() + " " + (e.amount() == null ? "—" : s(e.amount()))
                + (e.inSample() ? " [in the sample]" : " [own credit]") + " | " + e.how()).toList();
    }

    private static List<String> notes(PayStructureTryResponse r) {
        return r.notes().stream().map(n -> n.kind() + ": " + n.text()).toList();
    }

    private static String tag(PayStructureTryResponse.Line l) {
        return switch (l.section()) {
            case PAY_RATE_BREAKUP -> "[breakup]";
            case BENEFITS -> l.insidePayRate() ? "[inside]" : "[on top]";
            case EXTRA_PAY -> "[extra]";
        };
    }

    private static String s(BigDecimal amount) {
        return amount.toPlainString();
    }

    private static final List<String> SEEDED_LAW = List.of("EPF", "ESIC", "GRATUITY");

    // ================================================================================================== goldens

    @Test
    void example1_hourly100_oneHour_withEveryDefaultEchoed() {
        PayStructureSummaryResponse hourly = structure(HOURLY);
        PayStructureVersionResponse v1 = version(hourly.id(), hourly.inForce().versionId());

        PayStructureTryResponse r = tryIt(v1.versionId(), Sample.rate("100"));

        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 100.000000 · wages 50.000000 · addBack 0.000000",
                "worker 6.375000 · company 10.530000 · fund 0.000000 · wallet 93.625000",
                "companyCost 110.530000 · fee 8.000000 · beforeGst 118.530000 · gst 21.335400 · grand 139.865400 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 18.335000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 4.165000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 50.000000: Employee PF 6.000000, Employer EPF 1.835000, Employer EPS 4.165000, EDLI 0.250000, Admin Charges 0.250000",
                "ESIC base 50.000000: Employee ESIC 0.375000, Employer ESIC 1.625000",
                "GRATUITY base 50.000000: Gratuity 2.405000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 93.335000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 93.335000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();

        // What it was worked out for.
        assertThat(r.structureId()).isEqualTo(hourly.id());
        assertThat(r.vacancyType()).isEqualTo(HOURLY);
        assertThat(r.versionId()).isEqualTo(v1.versionId());
        assertThat(r.versionNo()).isEqualTo(1);
        assertThat(r.state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(r.asOf()).as("v1 started in the past, so today").isEqualTo(today());
        PayStructureTryResponse.InputsUsed in = r.inputsUsed();
        assertThat(in.payRate()).isEqualByComparingTo("100");
        assertThat(in.hours()).as("Hourly default").isEqualByComparingTo("1");
        assertThat(in.units()).isNull();
        assertThat(in.daysInMonth()).isEqualTo(30);
        assertThat(in.workedShifts()).as("Salary only").isNull();
        assertThat(in.minimumDailyWage()).isEqualByComparingTo("283");
        assertThat(in.workerAge()).isEqualTo(30);
        assertThat(in.esicEligible()).isTrue();
        assertThat(in.nightShift()).isFalse();
        assertThat(in.employeePfAlreadyThisMonth()).isEqualByComparingTo("0");
        UUID overtime = component(v1, OVERTIME_PAY).componentId();
        UUID festival = component(v1, FESTIVAL_PAY).componentId();
        assertThat(in.companyValues()).as("every company choice with its default").containsOnlyKeys(overtime, festival);
        assertThat(in.companyValues().get(overtime)).isEqualByComparingTo("2");
        assertThat(in.companyValues().get(festival)).isEqualByComparingTo("2");
        assertThat(r.serviceFeePercent()).isEqualByComparingTo("8");
        assertThat(r.gstPercent()).isEqualByComparingTo("18");
        assertThat(r.assumptions()).last().isEqualTo(
                new PayStructureTryResponse.Assumption("Service fee 8% (billing, example slab)", "8%", null));
        assertThat(r.assumptions()).hasSize(4);
        assertThat(r.statutoryVersionsUsed()).extracting(PayStructureTryResponse.StatutoryVersionUsed::code,
                        PayStructureTryResponse.StatutoryVersionUsed::effectiveFrom)
                .containsExactly(tuple("EPF", LocalDate.of(2026, 1, 1)), tuple("ESIC", LocalDate.of(2026, 1, 1)),
                        tuple("GRATUITY", LocalDate.of(2026, 1, 1)));
        assertThat(r.statutoryVersionsUsed()).allSatisfy(u -> assertThat(u.versionId()).isNotNull());
        assertThat(r.benefitPayout()).isEqualTo(BenefitPayout.WITH_EACH_CREDIT);
        assertThat(r.benefitPayoutLabel()).isEqualTo("With each credit");
        assertThat(r.overtime().componentId()).isEqualTo(overtime);
        assertThat(r.overtime().multiplier()).isEqualByComparingTo("2");
        assertThat(r.overtime().baseNames()).isEqualTo("Basic Pay");
        assertThat(r.overtime().startsAfterHours()).isEqualTo(1);
        assertThat(r.paidPerEvent()).extracting(PayStructureTryResponse.PaidPerEvent::event,
                        PayStructureTryResponse.PaidPerEvent::eventLabel, PayStructureTryResponse.PaidPerEvent::unit)
                .startsWith(tuple(PayEvent.OVERTIME_HOURS, "Approved overtime hours", "overtime hour"),
                        tuple(PayEvent.NIGHT_SHIFT, "Night shift", "night shift"),
                        tuple(PayEvent.WEEK_OFF_WORKED, "Week-off worked", "week-off day"));
        assertThat(r.lines()).allSatisfy(l -> assertThat(l.extraPayPart()).isFalse());
    }

    @Test
    void daily1000_isExample1TimesTen_andExample13sFestivalPay() {
        PayStructureTryResponse r = tryIt(inForce(DAILY), Sample.rate("1000"));

        assertThat(summary(r)).containsExactly(
                "earning 1000.000000 · floor 283.000000 · topUp 0.000000 · lowDay false",
                "total 1000.000000 · wages 500.000000 · addBack 0.000000",
                "worker 63.750000 · company 105.300000 · fund 0.000000 · wallet 936.250000",
                "companyCost 1105.300000 · fee 80.000000 · beforeGst 1185.300000 · gst 213.354000 · grand 1398.654000 · overtime 125.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 500.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 250.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 183.350000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 41.650000 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 25.000000 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 500.000000: Employee PF 60.000000, Employer EPF 18.350000, Employer EPS 41.650000, EDLI 2.500000, Admin Charges 2.500000",
                "ESIC base 500.000000: Employee ESIC 3.750000, Employer ESIC 16.250000",
                "GRATUITY base 500.000000: Gratuity 24.050000");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 125.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 933.350000 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 933.350000 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
        assertThat(r.inputsUsed().hours()).as("Daily default").isEqualByComparingTo("8");
        // Example 13: a festival worked on a ₹1,000 day pays ₹933.35 on top of the day's own pay.
        assertThat(r.paidPerEvent()).filteredOn(e -> e.event() == PayEvent.FESTIVAL_WORKED)
                .extracting(e -> s(e.amount())).containsExactly("933.350000");
    }

    @Test
    void example2_salary20000_26Shifts() {
        PayStructureTryResponse r = tryIt(inForce(SALARY), Sample.rate("20000").hours("0"));

        assertThat(summary(r)).containsExactly(
                "earning 20000.000000 · floor 8490.000000 · topUp 0.000000 · lowDay false",
                "total 21666.333333 · wages 10000.000000 · addBack 833.166667",
                "worker 1381.228750 · company 2281.464900 · fund 1666.333333 · wallet 18618.771250",
                "companyCost 23947.798233 · fee 1733.306667 · beforeGst 25681.104900 · gst 4622.598882 · grand 30303.703782 · overtime 83.333333");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 10000.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 5000.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 5000.000000 | Whatever is left of the Pay Rate (always last)",
                "[on top] Bonus 833.000000 | 8.33% of Basic Pay + Week-off Work Pay + Festival Pay",
                "[on top] Earned Leave 833.333333 | 1.25 days of pay a month (pay ÷ days in month)");
        assertThat(statutory(r)).containsExactly(
                "EPF base 10833.166667: Employee PF 1299.980000, Employer EPF 397.577217, Employer EPS 902.402783, EDLI 54.165833, Admin Charges 54.165833",
                "ESIC base 10833.166667: Employee ESIC 81.248750, Employer ESIC 352.077917",
                "GRATUITY base 10833.166667: Gratuity 521.075317");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 83.333333 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 666.666667 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 666.666667 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "NOTE: 50% rule (§2.4): the non-wage part is 53.8% of ₹21,666.33, so ₹833.17 is added back to every statutory base automatically. CA to confirm.");
        assertThat(r.inputsUsed().hours()).as("Salary ignores hours, even 0").isNull();
        assertThat(r.inputsUsed().workedShifts()).isEqualTo(26);
        assertThat(r.benefitPayout()).isEqualTo(BenefitPayout.INTO_FUND);
        assertThat(r.inputsUsed().companyValues()).hasSize(4);
    }

    @Test
    void example3_piece3x70_isALowDay() {
        PayStructureTryResponse r = tryIt(inForce(PIECE_RATE), Sample.rate("3").units("70"));

        assertThat(summary(r)).containsExactly(
                "earning 210.000000 · floor 283.000000 · topUp 0.000000 · lowDay true",
                "total 210.000000 · wages 185.299568 · addBack 0.000000",
                "worker 23.625695 · company 39.024089 · fund 0.000000 · wallet 186.374305",
                "companyCost 249.024089 · fee 16.800000 · beforeGst 265.824089 · gst 47.848336 · grand 313.672425 · overtime none");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 185.299568 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 0.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 0.000000 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 15.435454 | 8.33% of Basic Pay (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 9.264978 | 5% of Basic Pay");
        assertThat(statutory(r)).containsExactly(
                "EPF base 185.299568: Employee PF 22.235948, Employer EPF 6.800494, Employer EPS 15.435454, EDLI 0.926498, Admin Charges 0.926498",
                "ESIC base 185.299568: Employee ESIC 1.389747, Employer ESIC 6.022236",
                "GRATUITY base 185.299568: Gratuity 8.912909");
        assertThat(events(r)).containsExactly(
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 185.299568 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 185.299568 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).containsExactly(
                "WARN: Low-earning day (§2.2): Basic is squeezed to ₹185.30 so that Basic + inside Benefits fit inside ₹210.00, and allowances get 0. Piece Rate gets no top-up while the switch is Off (§8), so this day goes on the “below minimum wage” list for the RM.");
        assertThat(r.overtime()).isNull();
        assertThat(r.inputsUsed().units()).isEqualByComparingTo("70");
        assertThat(r.inputsUsed().hours()).isEqualByComparingTo("8");
    }

    @Test
    void example12_aDraftWithTheBonusOnBasicAndHra() {
        UUID hourlyId = structure(HOURLY).id();
        PayStructureVersionResponse draft = start(hourlyId);
        PayStructureVersionResponse.Component bonus = component(draft, STATUTORY_BONUS);
        long revision = revision(hourlyId);
        asSuperAdmin(() -> controller.updateComponent(hourlyId, bonus.componentId(), new UpdatePayComponentRequest(
                revision, bonus.name(), bonus.payslipName(), bonus.calculationMethod(), bonus.value(),
                bonus.insidePayRate(), bonus.companyMin(), bonus.companyMax(), bonus.countsAsWages(),
                bonus.statutoryCategoryIds(), List.of(component(draft, BASIC_PAY).componentId(),
                component(draft, ALLOWANCE).componentId(), component(draft, WEEK_OFF_WORK_PAY).componentId(),
                component(draft, FESTIVAL_PAY).componentId()), bonus.applyBonusCeiling(), bonus.paidWhen(),
                (PayComponentRequest.StartsAfterHours) null)));

        PayStructureTryResponse r = tryIt(draft.versionId(), Sample.rate("100").minimumDailyWage("283"));

        assertThat(r.state()).isEqualTo(PayStructureVersionState.DRAFT);
        assertThat(r.asOf()).isEqualTo(today());
        assertThat(summary(r)).containsExactly(
                "earning 100.000000 · floor 35.375000 · topUp 0.000000 · lowDay false",
                "total 100.000000 · wages 50.000000 · addBack 0.000000",
                "worker 6.375000 · company 10.530000 · fund 0.000000 · wallet 93.625000",
                "companyCost 110.530000 · fee 8.000000 · beforeGst 118.530000 · gst 21.335400 · grand 139.865400 · overtime 100.000000");
        assertThat(lines(r)).containsExactly(
                "[breakup] Basic Pay 50.000000 | 50% of Pay Rate, never below minimum wage",
                "[breakup] House Rent Allowance 25.000000 | 50% of Basic Pay, limited to what is left",
                "[breakup] Conveyance Allowance 16.252500 | Whatever is left of the Pay Rate (always last)",
                "[inside] Bonus 6.247500 | 8.33% of Basic Pay + House Rent Allowance (inside the rate) + 8.33% of Week-off Work Pay + Festival Pay (on top, when paid)",
                "[inside] Earned Leave 2.500000 | 5% of Basic Pay");
        assertThat(events(r)).containsExactly(
                "Overtime Pay 100.000000 [own credit] | 2 × hourly rate of Basic Pay, after 1 h",
                "Night Allowance 0.000000 [in the sample] | ₹0 per night shift",
                "Week-off Work Pay 91.252500 [own credit] | 1 × day pay (Basic Pay + House Rent Allowance + Conveyance Allowance), per week-off day",
                "Festival Pay 91.252500 [own credit] | (multiplier 2 − 1) × day pay, on top of that day’s pay",
                "Cancellation Compensation — [own credit] | from Payroll Settings → Cancellation");
        assertThat(notes(r)).isEmpty();
    }

    // ================================================================================================== company choices

    @Test
    void companyValues_outsideTheLimitsOrNotAChoice_are422_andAValidOneIsUsed() {
        PayStructureSummaryResponse hourly = structure(HOURLY);
        PayStructureVersionResponse v1 = version(hourly.id(), hourly.inForce().versionId());
        UUID overtime = component(v1, OVERTIME_PAY).componentId();
        UUID night = component(v1, NIGHT_ALLOWANCE).componentId();
        UUID unknown = UUID.randomUUID();

        assertOneProblem(refused(BusinessRuleException.class, v1.versionId(), Sample.rate("100").company(overtime, "4")),
                "companyValues[" + overtime + "]", "Overtime Pay must be between 1× and 3×.");
        assertOneProblem(refused(BusinessRuleException.class, v1.versionId(), Sample.rate("100").company(night, "10")),
                "companyValues[" + night + "]", night + " is not a company choice in this version.");
        BusinessRuleException two = refused(BusinessRuleException.class, v1.versionId(),
                Sample.rate("100").company(unknown, "1").company(overtime, "0.5"));
        assertThat(two).hasMessage("The Try it inputs have 2 problems. Fix them and try again.");
        assertThat(two.getFieldErrors()).containsExactly(
                new ApiError.FieldError("companyValues[" + unknown + "]",
                        unknown + " is not a company choice in this version."),
                new ApiError.FieldError("companyValues[" + overtime + "]", "Overtime Pay must be between 1× and 3×."));

        PayStructureTryResponse r = tryIt(v1.versionId(), Sample.rate("100").company(overtime, "3"));

        assertThat(r.overtime().perHour()).isEqualByComparingTo("150");
        assertThat(r.overtime().multiplier()).isEqualByComparingTo("3");
        assertThat(r.inputsUsed().companyValues().get(overtime)).isEqualByComparingTo("3");
        assertThat(r.totals().wallet()).as("the sample itself is unchanged").isEqualByComparingTo("93.625");
    }

    // ================================================================================================== the sample

    @Test
    void sampleValues_outOfRange_areEvery422AtOnce_andFieldsATypeDoesNotUseAreIgnored() {
        Sample bad = Sample.rate(null).minimumDailyWage("-1").hours("25").days(27).age(121).pfSoFar("-1")
                .fee("100.5").shifts(99);

        BusinessRuleException ex = refused(BusinessRuleException.class, inForce(HOURLY), bad);

        assertThat(ex).hasMessage("The Try it inputs have 7 problems. Fix them and try again.");
        assertThat(ex.getFieldErrors()).containsExactly(
                new ApiError.FieldError("payRate", "Enter a pay rate of 0 or more."),
                new ApiError.FieldError("minimumDailyWage", "Enter a daily minimum wage of 0 or more."),
                new ApiError.FieldError("hours", "Hours must be above 0 and at most 24."),
                new ApiError.FieldError("daysInMonth", "Days in this month must be from 28 to 31."),
                new ApiError.FieldError("workerAge", "Worker age must be from 0 to 120."),
                new ApiError.FieldError("employeePfAlreadyThisMonth", "Employee PF already deducted must be 0 or more."),
                new ApiError.FieldError("serviceFeePercent",
                        "Service fee must be between 0 and 100, with at most 4 decimals."));

        assertOneProblem(refused(BusinessRuleException.class, inForce(PIECE_RATE), Sample.rate("3")),
                "units", "Enter the pieces made: 0 or more.");
        assertOneProblem(refused(BusinessRuleException.class, inForce(SALARY), Sample.rate("20000").shifts(32)),
                "workedShifts", "Worked shifts must be from 0 to 31.");
        assertOneProblem(refused(BusinessRuleException.class, inForce(DAILY),
                Sample.rate("1000").minimumDailyWage(null)), "minimumDailyWage",
                "Enter a daily minimum wage of 0 or more.");

        PayStructureTryResponse fee = tryIt(inForce(DAILY), Sample.rate("1000").fee("10").units("5"));
        assertThat(fee.totals().fee()).isEqualByComparingTo("100");
        assertThat(fee.serviceFeePercent()).isEqualByComparingTo("10");
        assertThat(fee.assumptions()).last().extracting(PayStructureTryResponse.Assumption::label)
                .isEqualTo("Service fee 10% (billing, example slab)");
        assertThat(fee.inputsUsed().units()).as("units only on Piece Rate").isNull();
    }

    @Test
    void anUnknownVersion_is404() {
        ResourceNotFoundException ex = refused(ResourceNotFoundException.class, UUID.randomUUID(), Sample.rate("100"));

        assertThat(ex).hasMessage(PayStructureQueryService.VERSION_NOT_FOUND);
    }

    // ================================================================================================== asOf

    @Test
    void aSettingWithNoValueOnAsOf_is422_neverA500() {
        retract(PayrollSettingKey.NORMAL_WORKING_DAY_HOURS);

        assertOneProblem(refused(BusinessRuleException.class, inForce(HOURLY), Sample.rate("100")), null,
                "No value for “Normal working-day hours” on " + PayText.date(today()) + ".");
    }

    @Test
    void anAsOfBeforeEverySetting_namesEachMissingSetting() {
        LocalDate before = LocalDate.of(2025, 12, 31);

        BusinessRuleException ex = refused(BusinessRuleException.class, inForce(DAILY),
                Sample.rate("1000").asOf(before));

        assertThat(ex).hasMessage("The Try it inputs have 6 problems. Fix them and try again.");
        assertThat(ex.getFieldErrors()).extracting(ApiError.FieldError::message).containsExactly(
                "No value for “Normal working-day hours” on " + PayText.date(before) + ".",
                "No value for “Bonus base ceiling” on " + PayText.date(before) + ".",
                "No value for “GST” on " + PayText.date(before) + ".",
                "No value for “Minimum-wage top-up for Piece Rate” on " + PayText.date(before) + ".",
                "No value for “Bonus & EL payout: Daily / Hourly / Piece” on " + PayText.date(before) + ".",
                "No value for “Bonus & EL payout: Salary” on " + PayText.date(before) + ".");
    }

    @Test
    void anActiveVersionThatStartsLater_isTriedOnItsOwnDate() {
        UUID dailyId = structure(DAILY).id();
        start(dailyId);
        LocalDate later = today().plusDays(5);
        long revision = revision(dailyId);
        UUID v2 = asSuperAdmin(() -> controller.activate(dailyId,
                new PayStructureActivateRequest(later, "Starts later", revision)).data()).draft().versionId();

        PayStructureTryResponse r = tryIt(v2, Sample.rate("1000"));

        assertThat(r.state()).isEqualTo(PayStructureVersionState.ACTIVE);
        assertThat(r.versionNo()).isEqualTo(2);
        assertThat(r.asOf()).isEqualTo(later);
        assertThat(r.totals().wallet()).isEqualByComparingTo("936.25");
        assertThat(tryIt(v2, Sample.rate("1000").asOf(today())).asOf()).as("an explicit asOf wins")
                .isEqualTo(today());
        assertThat(tryIt(inForce(DAILY), Sample.rate("1000")).asOf()).as("v1 is still in force today")
                .isEqualTo(today());
    }

    // ================================================================================================== F17

    @Test
    void f17_aNewLawCategory_isOffInEveryVersion_andAddsNoStatutoryRow() {
        UUID lwf = statutoryService.createCategory(new CreateStatutoryCategoryCommand("LWF_TEST", "Welfare Test",
                new StatutoryProposal(today().minusDays(10), true, "Integration test", new StatutorySnapshot(true,
                        EligibilityRule.EVERYONE, null, EligibilityPeriod.MONTH, false,
                        List.of(new StatutorySnapshot.Row(null, "Welfare Company", PaidBy.COMPANY, "Not in any file",
                                true, new BigDecimal("1"), null, null, null, StatutoryRounding.UP)))))).categoryId();
        PayStructureSummaryResponse hourly = structure(HOURLY);
        UUID v1 = hourly.inForce().versionId();

        PayStructureVersionResponse version = version(hourly.id(), v1);
        assertThat(version.statutoryCategories()).filteredOn(s -> s.statutoryCategoryId().equals(lwf))
                .extracting(PayStructureVersionResponse.StatutorySwitch::enabled,
                        PayStructureVersionResponse.StatutorySwitch::activeInLaw)
                .containsExactly(tuple(false, true));
        assertThat(switchRows.findByPayStructureVersionId(v1))
                .extracting(PayStructureStatutoryCategory::getStatutoryCategoryId).doesNotContain(lwf);

        PayStructureTryResponse r = tryIt(v1, Sample.rate("100"));

        assertThat(r.statutoryRows()).extracting(PayStructureTryResponse.StatutoryRow::categoryCode).doesNotContain(
                "LWF_TEST").containsOnly(SEEDED_LAW.toArray(String[]::new));
        assertThat(r.statutoryVersionsUsed()).extracting(PayStructureTryResponse.StatutoryVersionUsed::code)
                .containsExactlyElementsOf(SEEDED_LAW);
        assertThat(r.totals().wallet()).isEqualByComparingTo("93.625");
        assertThat(r.totals().companyStatutory()).isEqualByComparingTo("10.53");
    }

    // ================================================================================================== authorization

    @Test
    void tryIt_needsOnlySetupView() {
        UUID v1 = inForce(HOURLY);

        assertThat(tryIt(v1, Sample.rate("100")).totals().wallet()).isEqualByComparingTo("93.625");
        actingAs(UUID.randomUUID(), false, List.of(), () -> {
            assertThatThrownBy(() -> controller.tryIt(v1, Sample.rate("100").request()))
                    .isInstanceOf(AccessDeniedException.class);
            return null;
        });
    }
}
