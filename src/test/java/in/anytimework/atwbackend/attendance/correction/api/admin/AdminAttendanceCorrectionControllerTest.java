package in.anytimework.atwbackend.attendance.correction.api.admin;

import in.anytimework.atwbackend.attendance.correction.application.AttendanceCorrectionService;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionCommand;
import in.anytimework.atwbackend.attendance.correction.application.CorrectionPreviewView;
import in.anytimework.atwbackend.attendance.domain.AttendanceStatus;
import in.anytimework.atwbackend.attendance.domain.CorrectionFacts;
import in.anytimework.atwbackend.payroll.application.lookup.CorrectionPreview;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.GlobalExceptionHandler;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The correction endpoints' HTTP side (payroll redesign step 2a-2, plan §18 AS-44, AS-56): the Bean Validation of the
 * preview and submit bodies (a blank or too long reason, negative overtime minutes, units with more than 2 decimals, a
 * missing or malformed fingerprint are all 400 VALIDATION_ERROR naming the field, and the service is never called),
 * the command the controller hands the service ({@code absent} left out means false; the fingerprint passed apart),
 * the acting admin, the preview's JSON, and the error mapping of the service's refusals (409 for amounts that changed,
 * 422 for a business rule). Runs the real Spring MVC binding, validation, JSON writing and exception handling against
 * the controller with a mocked service: no Spring context and no security. The integration tests call the controllers
 * directly, which skips {@code @Valid}; this is where it is covered.
 */
class AdminAttendanceCorrectionControllerTest {

    private static final String BASE = ApiVersions.V1 + "/admin/attendance";
    private static final UUID ASSIGNMENT = UUID.randomUUID();
    private static final LocalDate OCT_5 = LocalDate.of(2026, 10, 5);
    private static final String PREVIEW = BASE + "/assignments/" + ASSIGNMENT + "/days/2026-10-05/corrections/preview";
    private static final String SUBMIT = BASE + "/assignments/" + ASSIGNMENT + "/days/2026-10-05/corrections";
    /** 09:00, 18:00 and 20:00 IST on 5 Oct 2026. */
    private static final Instant NINE_AM = Instant.parse("2026-10-05T03:30:00Z");
    private static final Instant SIX_PM = Instant.parse("2026-10-05T12:30:00Z");
    private static final Instant EIGHT_PM = Instant.parse("2026-10-05T14:30:00Z");
    private static final String FINGERPRINT = "0123456789abcdef".repeat(4);
    private static final String REASON = "The worker stayed until 20:00.";
    private static final String AMOUNTS_CHANGED = "The amounts changed since they were reviewed (the month was "
            + "released, or another change reached this day). Review the correction again.";

    private final AttendanceCorrectionService service = mock(AttendanceCorrectionService.class);
    private final CurrentAdmin currentAdmin = mock(CurrentAdmin.class);
    private final UUID adminId = UUID.randomUUID();

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new AdminAttendanceCorrectionController(service, currentAdmin))
            .setControllerAdvice(new GlobalExceptionHandler(
                    Clock.fixed(Instant.parse("2026-12-25T10:00:00Z"), ZoneOffset.UTC)))
            .build();

    @BeforeEach
    void signIn() {
        when(currentAdmin.id()).thenReturn(Optional.of(adminId));
    }

    // ================================================================================================ validation

    @Test
    void previewWithABlankReason_isA400NamingTheReason_andNeverReachesTheService() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + EIGHT_PM + "\"", "   ")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Request validation failed"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("reason"));

        verifyNoInteractions(service);
    }

    @Test
    void previewWithNegativeOvertimeMinutes_isA400NamingThem() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + EIGHT_PM
                                + "\",\"overtimeMinutes\":-30", REASON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("overtimeMinutes"));

        verifyNoInteractions(service);
    }

    @Test
    void previewWithUnitsOfThreeDecimals_isA400NamingThem() throws Exception {
        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + SIX_PM
                                + "\",\"unitsCompleted\":44.125", REASON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("unitsCompleted"));

        verifyNoInteractions(service);
    }

    @Test
    void submitWithoutAFingerprint_isA400NamingIt() throws Exception {
        mvc.perform(post(SUBMIT).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + SIX_PM + "\"", REASON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("fingerprint"));

        verifyNoInteractions(service);
    }

    @Test
    void submitWithAnUpperCaseFingerprint_isA400NamingIt() throws Exception {
        mvc.perform(post(SUBMIT).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + SIX_PM
                                + "\",\"fingerprint\":\"" + FINGERPRINT.toUpperCase() + "\"", REASON)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("fingerprint"));

        verifyNoInteractions(service);
    }

    @Test
    void submitWithAReasonOf501Characters_isA400NamingTheReason() throws Exception {
        mvc.perform(post(SUBMIT).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"absent\":true,\"fingerprint\":\"" + FINGERPRINT + "\"", "x".repeat(501))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("reason"));

        verifyNoInteractions(service);
    }

    // ================================================================================================= the calls

    /**
     * A valid preview reaches the service for the path's assignment and date, as the signed-in admin, with
     * {@code absent} false when it is left out, and the preview is written with its corrections, months and
     * self-approval answer.
     */
    @Test
    void aValidPreview_reachesTheServiceAsTheSignedInAdmin_andWritesThePreview() throws Exception {
        CorrectionPreview.CreditCorrection dayFix = new CorrectionPreview.CreditCorrection(UUID.randomUUID(), "DAY",
                YearMonth.of(2026, 10), "RELEASED", "AT_ONCE", new BigDecimal("88.888889"), BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("88.888889"), List.of(), List.of(),
                List.of());
        CorrectionPreviewView view = new CorrectionPreviewView(ASSIGNMENT, OCT_5, 81,
                CorrectionFacts.prior(AttendanceStatus.PRESENT, NINE_AM, SIX_PM, null, 0),
                new CorrectionFacts(AttendanceStatus.PRESENT, NINE_AM, EIGHT_PM, null, 90, false), List.of(dayFix),
                List.of("OVERTIME"), List.of(), new BigDecimal("88.888889"), new BigDecimal("88.888889"),
                FINGERPRINT, List.of(YearMonth.of(2026, 10)),
                new CorrectionPreviewView.SelfApproval(false, "Another admin with the approve permission will "
                        + "review it."), null);
        when(service.preview(eq(ASSIGNMENT), eq(OCT_5), any(), eq(adminId))).thenReturn(view);

        mvc.perform(post(PREVIEW).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"checkInAt\":\"" + NINE_AM + "\",\"checkOutAt\":\"" + EIGHT_PM
                                + "\",\"overtimeMinutes\":90", REASON)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.assignmentId").value(ASSIGNMENT.toString()))
                .andExpect(jsonPath("$.data.date").value("2026-10-05"))
                .andExpect(jsonPath("$.data.prior.status").value("PRESENT"))
                .andExpect(jsonPath("$.data.corrected.checkOutAt").value("2026-10-05T14:30:00Z"))
                .andExpect(jsonPath("$.data.corrected.overtimeMinutes").value(90))
                .andExpect(jsonPath("$.data.corrections[0].creditType").value("DAY"))
                .andExpect(jsonPath("$.data.corrections[0].payrollMonth").value("2026-10"))
                .andExpect(jsonPath("$.data.newCreditTypes[0]").value("OVERTIME"))
                .andExpect(jsonPath("$.data.paidInMonths[0]").value("2026-10"))
                .andExpect(jsonPath("$.data.fingerprint").value(FINGERPRINT))
                .andExpect(jsonPath("$.data.selfApproval.willSelfApprove").value(false))
                .andExpect(jsonPath("$.data.selfApproval.waitsBecause")
                        .value("Another admin with the approve permission will review it."));

        ArgumentCaptor<CorrectionCommand> command = ArgumentCaptor.forClass(CorrectionCommand.class);
        verify(service).preview(eq(ASSIGNMENT), eq(OCT_5), command.capture(), eq(adminId));
        assertThat(command.getValue())
                .isEqualTo(new CorrectionCommand(NINE_AM, EIGHT_PM, null, 90, false, REASON));
    }

    /**
     * A submit hands the service the command ({@code absent} true as sent) and the fingerprint apart; the service's
     * refusal for amounts that changed since the preview is a 409 with its text.
     */
    @Test
    void aSubmit_handsTheServiceTheCommandAndTheFingerprint_andAChangedAmountIsA409() throws Exception {
        when(service.submit(eq(ASSIGNMENT), eq(OCT_5), any(), eq(FINGERPRINT), eq(adminId)))
                .thenThrow(new ConflictException(AMOUNTS_CHANGED));

        mvc.perform(post(SUBMIT).contentType(MediaType.APPLICATION_JSON)
                        .content(body("\"absent\":true,\"fingerprint\":\"" + FINGERPRINT + "\"",
                                "The worker didn't come.")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"))
                .andExpect(jsonPath("$.error.message").value(AMOUNTS_CHANGED));

        ArgumentCaptor<CorrectionCommand> command = ArgumentCaptor.forClass(CorrectionCommand.class);
        verify(service).submit(eq(ASSIGNMENT), eq(OCT_5), command.capture(), eq(FINGERPRINT), eq(adminId));
        assertThat(command.getValue())
                .isEqualTo(new CorrectionCommand(null, null, null, null, true, "The worker didn't come."));
    }

    /** The checker's preview of a request that isn't a correction: the service's refusal is a 422 with its text. */
    @Test
    void theCheckersPreviewOfAnotherRequest_isA422WithTheServicesText() throws Exception {
        UUID approvalId = UUID.randomUUID();
        String refused = "Only a correction request has a correction preview.";
        when(service.previewForChecker(approvalId, adminId)).thenThrow(new BusinessRuleException(refused));

        mvc.perform(get(BASE + "/approvals/" + approvalId + "/correction-preview"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code").value("BUSINESS_RULE_VIOLATION"))
                .andExpect(jsonPath("$.error.message").value(refused));

        verify(service).previewForChecker(approvalId, adminId);
    }

    /** A JSON body: {@code fields} (already JSON, may be empty) and the reason. */
    private static String body(String fields, String reason) {
        return "{" + (fields.isEmpty() ? "" : fields + ",") + "\"reason\":\"" + reason + "\"}";
    }
}
