package in.anytimework.atwbackend.wallet.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import in.anytimework.atwbackend.wallet.api.admin.dto.MarkWithdrawalPaidRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalAmountRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalQuoteResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalReasonRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalSummaryResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalVersionRequest;
import in.anytimework.atwbackend.wallet.application.WithdrawalSearchCriteria;
import in.anytimework.atwbackend.wallet.application.WithdrawalService;
import in.anytimework.atwbackend.wallet.application.WithdrawalSummaryView;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

/**
 * Withdrawals from a worker's Earnings (wallet v1): an admin asks for one on the worker's behalf, and finance pays it
 * by hand in the bank portal and records each step. Performs no business logic beyond unwrapping
 * {@link WithdrawalService}'s views; the signed-in admin is passed as the actor of every change.
 */
@Tag(name = "Wallet - Withdrawals", description = "Withdrawals from a worker's Earnings, asked for by an admin for "
        + "the worker and paid by hand by finance. REQUESTED → PROCESSING (taken to the bank) → PAID (with the bank's "
        + "UTR); a paid one can be RETURNED by the bank. Before PROCESSING it can be REJECTED or CANCELLED; a "
        + "PROCESSING one can FAIL. Failed, returned, rejected and cancelled withdrawals give the whole amount back to "
        + "Available. A worker has at most one withdrawal asked for or being processed. The admin who asked for a "
        + "withdrawal can't take it further (a Super Admin neither), but may cancel it. Every action sends the "
        + "withdrawal's `version`: a stale screen gets 409 CONFLICT.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/wallet")
public class AdminWithdrawalController {

    private static final String REQUEST_CHECKS = """
            The checks run in this order, the first failure winning: the worker exists (404; a deleted worker can \
            still withdraw) → no withdrawal is asked for or being processed (409 `WITHDRAWAL_ALREADY_OPEN`, naming \
            it) → the wallet settings have a value today (500 `WALLET_SETTING_NOT_CONFIGURED`) → the amount is at \
            least the minimum (422 `BELOW_MINIMUM_WITHDRAWAL`) → the amount is at most Available (422 \
            `INSUFFICIENT_BALANCE`, naming Available) → the bank account is verified, with an account number, an \
            IFSC code and the holder's name (422 `BANK_NOT_VERIFIED`, naming what is missing) → the charge leaves \
            something to send (422 `AMOUNT_NOT_ENOUGH_FOR_CHARGE`). The month's free withdrawals are counted in \
            India time: the asked-for, processing and paid withdrawals of this calendar month. After them, each \
            withdrawal pays the extra-withdrawal charge, taken out of the amount.""";

    private static final String VERSION_RULE = """
            Send the `version` the screen shows: 409 `CONFLICT` when someone else changed the withdrawal since \
            ("This withdrawal was changed by someone else. Refresh and try again."). 404 for an unknown id.""";

    private final WithdrawalService withdrawalService;
    private final CurrentAdmin currentAdmin;

    public AdminWithdrawalController(WithdrawalService withdrawalService, CurrentAdmin currentAdmin) {
        this.withdrawalService = withdrawalService;
        this.currentAdmin = currentAdmin;
    }

    @Operation(summary = "Preview a withdrawal", description = """
            **Permission:** `wallet.withdraw`.

            What a withdrawal of `amount` would cost now, to show before the admin confirms it: the charge, what the \
            bank would send, Available before and after, which withdrawal of the month it would be and the free \
            withdrawals left. Saves nothing. A request right after it can still differ if something changes in \
            between (another withdrawal, a cancel, a new month or a setting that starts today).

            """ + REQUEST_CHECKS)
    @Parameter(name = "workerId", description = "Worker id.")
    @PostMapping("/workers/{workerId}/withdrawals/quote")
    @PreAuthorize("@authz.has('wallet.withdraw')")
    public ApiResponse<WithdrawalQuoteResponse> quote(@PathVariable UUID workerId,
                                                      @Valid @RequestBody WithdrawalAmountRequest request) {
        return ApiResponse.ok(WithdrawalQuoteResponse.from(withdrawalService.quote(workerId, request.amount())));
    }

    @Operation(summary = "Ask for a withdrawal for a worker", description = """
            **Permission:** `wallet.withdraw`.

            Asks for a withdrawal of `amount` on the worker's behalf (`REQUESTED`). The amount, the charge, what the \
            bank receives, the month's place and free count, and a copy of the bank account are kept with it: a later \
            settings or bank change doesn't alter it. Two requests for one worker at the same moment run one after \
            the other, so the second gets 409.

            """ + REQUEST_CHECKS)
    @Parameter(name = "workerId", description = "Worker id.")
    @PostMapping("/workers/{workerId}/withdrawals")
    @PreAuthorize("@authz.has('wallet.withdraw')")
    public ApiResponse<WithdrawalResponse> request(@PathVariable UUID workerId,
                                                   @Valid @RequestBody WithdrawalAmountRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(
                withdrawalService.request(workerId, request.amount(), currentAdmin.requireId())));
    }

    @Operation(summary = "List withdrawals (the finance queue)", description = """
            **Permission:** `wallet.view`.

            Every worker's withdrawals, oldest first by default, so the queue is worked in order. Filter by \
            `status` (one or more), `workerId`, and the India dates asked for (`requestedFrom` and `requestedTo`, \
            both included, each from 2000-01-01 to 9999-12-31; another date, or `requestedFrom` after \
            `requestedTo`, is a 400). Each row shows only the last 4 characters of the account number; open one for \
            the full bank details. Allowed `sort` values: `requestedAt`, `amount`.""")
    @Parameter(name = "status", description = "Only these statuses: `REQUESTED`, `PROCESSING`, `PAID`, `FAILED`, "
            + "`RETURNED`, `REJECTED`, `CANCELLED`. Leave it out for all.")
    @Parameter(name = "workerId", description = "Only this worker's withdrawals.")
    @Parameter(name = "requestedFrom", description = "Asked for on or after this India date, `yyyy-MM-dd`.")
    @Parameter(name = "requestedTo", description = "Asked for on or before this India date, `yyyy-MM-dd`.")
    @GetMapping("/withdrawals")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<PageResponse<WithdrawalSummaryResponse>> list(
            @RequestParam(required = false) Set<WithdrawalStatus> status,
            @RequestParam(required = false) UUID workerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate requestedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate requestedTo,
            @SortDefault(sort = "requestedAt", direction = Sort.Direction.ASC) Pageable pageable) {
        WithdrawalSearchCriteria criteria = new WithdrawalSearchCriteria(status, workerId, requestedFrom, requestedTo);
        PageResponse<WithdrawalSummaryView> page = withdrawalService.list(criteria, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(WithdrawalSummaryResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a withdrawal", description = """
            **Permission:** `wallet.view`.

            The withdrawal in full: the money, the bank account it is paid to, and who did each step, when and why. \
            The bank details are shown in full only with `workers.view_bank_details`; otherwise the holder name, \
            bank name and account number show only their last 4 characters, and the IFSC only its first 2 and last \
            2 (`bank.unmasked` says which). 404 for an unknown id.""")
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @GetMapping("/withdrawals/{withdrawalId}")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<WithdrawalResponse> get(@PathVariable UUID withdrawalId) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.get(withdrawalId)));
    }

    @Operation(summary = "Take a withdrawal to the bank", description = """
            **Permission:** `wallet.payout`.

            `REQUESTED` → `PROCESSING`: finance has started paying it in the bank portal. From now on it can't be \
            cancelled. 422 `BUSINESS_RULE_VIOLATION` when it is not `REQUESTED`; 422 `SAME_ADMIN_NOT_ALLOWED` for \
            the admin who asked for it (a Super Admin too). """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/processing")
    @PreAuthorize("@authz.has('wallet.payout')")
    public ApiResponse<WithdrawalResponse> startProcessing(@PathVariable UUID withdrawalId,
                                                           @Valid @RequestBody WithdrawalVersionRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(
                withdrawalService.startProcessing(withdrawalId, request.version(), currentAdmin.requireId())));
    }

    @Operation(summary = "Mark a withdrawal paid", description = """
            **Permission:** `wallet.payout`.

            `PROCESSING` → `PAID`, with the bank's reference for the payment (`utr`). Spaces are removed and letters \
            made upper case; it must then be 6 to 30 letters or digits (422, field `utr`) and not recorded on another \
            withdrawal (409 `DUPLICATE_UTR`, naming it). 422 `BUSINESS_RULE_VIOLATION` when it is not \
            `PROCESSING`; 422 `SAME_ADMIN_NOT_ALLOWED` for the admin who asked for it. """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/paid")
    @PreAuthorize("@authz.has('wallet.payout')")
    public ApiResponse<WithdrawalResponse> markPaid(@PathVariable UUID withdrawalId,
                                                    @Valid @RequestBody MarkWithdrawalPaidRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.markPaid(withdrawalId, request.version(),
                request.utr(), currentAdmin.requireId())));
    }

    @Operation(summary = "Mark a withdrawal failed", description = """
            **Permission:** `wallet.payout`.

            `PROCESSING` → `FAILED`: the bank could not pay it. The whole amount, charge included, goes back to \
            Available. `reason` is required (422, field `reason`). 422 `BUSINESS_RULE_VIOLATION` when it is not \
            `PROCESSING`; 422 `SAME_ADMIN_NOT_ALLOWED` for the admin who asked for it. """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/failed")
    @PreAuthorize("@authz.has('wallet.payout')")
    public ApiResponse<WithdrawalResponse> markFailed(@PathVariable UUID withdrawalId,
                                                      @Valid @RequestBody WithdrawalReasonRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.markFailed(withdrawalId, request.version(),
                request.reason(), currentAdmin.requireId())));
    }

    @Operation(summary = "Mark a paid withdrawal returned", description = """
            **Permission:** `wallet.payout`.

            `PAID` → `RETURNED`: the bank sent the money back. The whole amount, charge included, goes back to \
            Available; the UTR stays on the withdrawal. `reason` is required (422, field `reason`). 422 \
            `BUSINESS_RULE_VIOLATION` when it is not `PAID`; 422 `SAME_ADMIN_NOT_ALLOWED` for the admin who asked \
            for it. """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/returned")
    @PreAuthorize("@authz.has('wallet.payout')")
    public ApiResponse<WithdrawalResponse> markReturned(@PathVariable UUID withdrawalId,
                                                        @Valid @RequestBody WithdrawalReasonRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.markReturned(withdrawalId, request.version(),
                request.reason(), currentAdmin.requireId())));
    }

    @Operation(summary = "Reject a withdrawal", description = """
            **Permission:** `wallet.payout`.

            `REQUESTED` → `REJECTED`: finance refuses it before taking it to the bank. The whole amount goes back to \
            Available. `reason` is required (422, field `reason`). 422 `BUSINESS_RULE_VIOLATION` when it is not \
            `REQUESTED`; 422 `SAME_ADMIN_NOT_ALLOWED` for the admin who asked for it. """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/reject")
    @PreAuthorize("@authz.has('wallet.payout')")
    public ApiResponse<WithdrawalResponse> reject(@PathVariable UUID withdrawalId,
                                                  @Valid @RequestBody WithdrawalReasonRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.reject(withdrawalId, request.version(),
                request.reason(), currentAdmin.requireId())));
    }

    @Operation(summary = "Cancel a withdrawal", description = """
            **Permission:** `wallet.withdraw`.

            `REQUESTED` → `CANCELLED`: the request is withdrawn before finance takes it to the bank. Anyone allowed \
            to ask for withdrawals may cancel one, the admin who asked for it included. The whole amount goes back \
            to Available. `reason` is optional. 422 `BUSINESS_RULE_VIOLATION` when it is not `REQUESTED` (a \
            withdrawal being processed can't be cancelled). """ + VERSION_RULE)
    @Parameter(name = "withdrawalId", description = "Withdrawal id.")
    @PostMapping("/withdrawals/{withdrawalId}/cancel")
    @PreAuthorize("@authz.has('wallet.withdraw')")
    public ApiResponse<WithdrawalResponse> cancel(@PathVariable UUID withdrawalId,
                                                  @Valid @RequestBody WithdrawalReasonRequest request) {
        return ApiResponse.ok(WithdrawalResponse.from(withdrawalService.cancel(withdrawalId, request.version(),
                request.reason(), currentAdmin.requireId())));
    }
}
