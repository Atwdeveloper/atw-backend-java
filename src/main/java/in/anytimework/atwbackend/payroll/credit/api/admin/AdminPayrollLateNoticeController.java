package in.anytimework.atwbackend.payroll.credit.api.admin;

import in.anytimework.atwbackend.payroll.credit.api.admin.dto.LateNoticeArrearsResponse;
import in.anytimework.atwbackend.payroll.credit.application.LateNoticeArrearsQueryService;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only admin list of late government notices and their arrears (step 2a-3, plan §18 AS-22, AT-10). A late notice
 * is a statutory change a Super Admin saved for a date that had already started; payroll posts arrears for the credits
 * already made for its dates when it only changes rates. This list shows each notice's progress and what was posted,
 * under the credits' permission ({@code payroll.view_credits}), like the corrections list (no new permission).
 *
 * <p>Flow: {@link #list} → {@link LateNoticeArrearsQueryService#list} → the statutory reader and two payroll queries.</p>
 */
@Tag(name = "Payroll - Late notices", description = "Read-only list of late government notices: what payroll did "
        + "about the credits already made for their dates (arrears posted, or to settle by hand).")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/payroll/late-notices")
public class AdminPayrollLateNoticeController {

    private final LateNoticeArrearsQueryService lateNotices;

    public AdminPayrollLateNoticeController(LateNoticeArrearsQueryService lateNotices) {
        this.lateNotices = lateNotices;
    }

    @Operation(summary = "List late notices and their arrears", description = """
            **Permission:** `payroll.view_credits`.

            Every late government notice (a statutory change saved with `lateNotice` for a date that had already \
            started), newest saved first, not paginated (a few a year). Each has its category, its dates \
            (`effectiveFrom`, and `effectiveTo` = the day before the category's next live version, left out while \
            open), the `reason`, who saved it and when (`savedBy`, `savedAt`), and the `rateChanges` (each row \
            whose rate it changes, old and new rate).

            `status` says what payroll did about the credits already made for its dates: `NOT_STARTED` (not picked \
            up yet: payroll does right after the save, and checks every night), `PENDING` (started, not finished: \
            days still to look at, the settle time after the save not over yet, or a pass with a failed day; the \
            next night runs it again), `DONE` (every credit got its arrears, needed none, or was flagged \
            `ARREARS_NOT_AUTOMATIC`) or `NOT_AUTOMATIC` (it isn't only a rate change, `notAutomaticReason` says \
            what else changes: payroll works out no arrears for it; settle them by hand). A credit payroll \
            couldn't work out (a line capped at a ceiling, moved at an age or cut by an earlier correction, a \
            version that differs from the notice in more than rates, or a saved calculation that can't be read) \
            gets no arrears on any row and is on the anomalies list as `ARREARS_NOT_AUTOMATIC` instead (once per \
            notice and credit).

            What was posted: `daysPosted` (one correction per assignment and day, on the corrections list with \
            `source=LATE_NOTICE`), `creditsPosted` (one correction credit per credit already made, FORFEITED ones \
            not counted) and the signed changes `workerStatutoryTotal` and `companyStatutoryTotal` (6 decimals). \
            `lastRunAt`, `completedAt` and `lastSummary` tell the last run. Fields that don't apply are left out.""")
    @GetMapping
    @PreAuthorize("@authz.has('payroll.view_credits')")
    public ApiResponse<List<LateNoticeArrearsResponse>> list() {
        return ApiResponse.ok(lateNotices.list().stream().map(LateNoticeArrearsResponse::from).toList());
    }
}
