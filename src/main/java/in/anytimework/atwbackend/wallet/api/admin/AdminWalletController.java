package in.anytimework.atwbackend.wallet.api.admin;

import in.anytimework.atwbackend.payroll.application.lookup.WorkerEarningsLookup;
import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.EarningLineResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.NegativeBalanceResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WalletSummaryResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WithdrawalSummaryResponse;
import in.anytimework.atwbackend.wallet.application.NegativeBalanceService;
import in.anytimework.atwbackend.wallet.application.NegativeBalanceView;
import in.anytimework.atwbackend.wallet.application.WalletBalanceService;
import in.anytimework.atwbackend.wallet.application.WithdrawalService;
import in.anytimework.atwbackend.wallet.application.WithdrawalSummaryView;
import in.anytimework.atwbackend.wallet.domain.WithdrawalStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.SortDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.YearMonth;
import java.util.Set;
import java.util.UUID;

/**
 * A worker's wallet for the admin screens (wallet v1): the balance, the Earnings page and the worker's withdrawals,
 * and the workers below zero (slice 3). Read-only for the caller; asking for a withdrawal and the finance steps are in {@link AdminWithdrawalController}. Performs no
 * business logic beyond unwrapping the services' views.
 */
@Tag(name = "Wallet - Earnings", description = "A worker's Earnings: what payroll has credited them (Released, "
        + "Pending, Trial pay) and what can be withdrawn now (Available = Released − the withdrawals on their way − the "
        + "withdrawals paid). The wallet keeps no copy of pay: every figure is read fresh. A deleted worker keeps their "
        + "wallet; only an id that was never a worker gives 404.")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/wallet")
public class AdminWalletController {

    private final WalletBalanceService walletBalanceService;
    private final WithdrawalService withdrawalService;
    private final NegativeBalanceService negativeBalanceService;

    public AdminWalletController(WalletBalanceService walletBalanceService, WithdrawalService withdrawalService,
                                 NegativeBalanceService negativeBalanceService) {
        this.walletBalanceService = walletBalanceService;
        this.withdrawalService = withdrawalService;
        this.negativeBalanceService = negativeBalanceService;
    }

    @Operation(summary = "List the workers below zero", description = """
            **Permission:** `wallet.view`.

            The workers whose `available` is below zero. Only payroll can put a worker there: an automatic posting \
            or release lowered pay they had already withdrawn (an admin's attendance correction that would do it is \
            refused with 422 `CORRECTION_MAKES_BALANCE_NEGATIVE`). Their new withdrawals are refused until pay covers \
            it. Every read checks each listed worker again first, so the amounts are current and a worker back at \
            zero or more is gone. Paginated (default size 100), longest below zero first. Allowed `sort` values: \
            `firstSeenAt`, `updatedAt`.""")
    @GetMapping("/negative-balances")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<PageResponse<NegativeBalanceResponse>> negativeBalances(
            @SortDefault(sort = "firstSeenAt", direction = Sort.Direction.ASC) Pageable pageable) {
        PageResponse<NegativeBalanceView> page = negativeBalanceService.list(pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(NegativeBalanceResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "Get a worker's wallet", description = """
            **Permission:** `wallet.view`.

            The worker's figures now: `available` (what can be withdrawn), `released`, `pending`, `trialPay`, \
            `onTheWay` (withdrawals asked for or being processed) and `withdrawn` (paid withdrawals), in rupees with 2 \
            decimals. `belowZero` is true when payroll lowered the worker's pay after a withdrawal: then no withdrawal \
            can be requested until new pay covers it. Also: the open withdrawal (left out when there is none), this \
            India month's free withdrawals with the minimum and the charge in force today (`thisMonth`), and whether \
            the bank account can be paid (`bankAccount`, last 4 characters only). 404 for an id that was never a \
            worker. 500 `WALLET_SETTING_NOT_CONFIGURED` when a wallet setting has no value today.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @GetMapping("/workers/{workerId}")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<WalletSummaryResponse> summary(@PathVariable UUID workerId) {
        return ApiResponse.ok(WalletSummaryResponse.from(walletBalanceService.summary(workerId)));
    }

    @Operation(summary = "List a worker's earnings", description = """
            **Permission:** `wallet.view`.

            The worker's credits from payroll, each with its day, company, type, status and net pay: HELD (trial pay \
            waiting for the trial's outcome), PENDING (Salary pay waiting for its release) and RELEASED (withdrawable). \
            Forfeited trial pay is never shown. Paginated (default size 100). The order is fixed, newest first: a \
            `sort` parameter answers **400** `VALIDATION_ERROR`. A single credit is never rounded, so a month's lines \
            need not add up to its rounded total in the summary. 404 for an id that was never a worker.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "payrollMonth", description = "Only the credits paid in this month, `yyyy-MM`. Leave it out "
            + "for every month.")
    @Parameter(name = "status", description = "Only these statuses: any of `HELD`, `PENDING` and `RELEASED` (another "
            + "value is a 400). Leave it out for all three.")
    @GetMapping("/workers/{workerId}/earnings")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<PageResponse<EarningLineResponse>> earnings(
            @PathVariable UUID workerId,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth payrollMonth,
            @RequestParam(required = false) Set<String> status,
            Pageable pageable) {
        PageResponse<WorkerEarningsLookup.EarningLine> page =
                walletBalanceService.earnings(workerId, payrollMonth, status, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(EarningLineResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }

    @Operation(summary = "List a worker's withdrawals", description = """
            **Permission:** `wallet.view`.

            Every withdrawal of the worker, a deleted worker's included, newest first by default. Each row shows the \
            amount, the charge inside it, what the bank sends, the status and only the last 4 characters of the \
            account number. Allowed `sort` values: `requestedAt`, `amount`. 404 for an id that was never a worker.""")
    @Parameter(name = "workerId", description = "Worker id.")
    @Parameter(name = "status", description = "Only these statuses: `REQUESTED`, `PROCESSING`, `PAID`, `FAILED`, "
            + "`RETURNED`, `REJECTED`, `CANCELLED`. Leave it out for all.")
    @GetMapping("/workers/{workerId}/withdrawals")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<PageResponse<WithdrawalSummaryResponse>> withdrawals(
            @PathVariable UUID workerId,
            @RequestParam(required = false) Set<WithdrawalStatus> status,
            @SortDefault(sort = "requestedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        PageResponse<WithdrawalSummaryView> page = withdrawalService.listForWorker(workerId, status, pageable);
        return ApiResponse.ok(new PageResponse<>(page.content().stream().map(WithdrawalSummaryResponse::from).toList(),
                page.page(), page.size(), page.totalElements(), page.totalPages(), page.first(), page.last()));
    }
}
