package in.anytimework.atwbackend.wallet.api.admin;

import in.anytimework.atwbackend.shared.api.ApiResponse;
import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.wallet.api.admin.dto.ScheduleWalletSettingChangeRequest;
import in.anytimework.atwbackend.wallet.api.admin.dto.WalletSettingChangeResponse;
import in.anytimework.atwbackend.wallet.api.admin.dto.WalletSettingResponse;
import in.anytimework.atwbackend.wallet.application.WalletSettingService;
import in.anytimework.atwbackend.wallet.domain.WalletSettingKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Wallet → Settings (wallet v1, build spec D16): the minimum withdrawal, the free withdrawals per month and the charge
 * per extra withdrawal. Thin: maps requests to commands and views to responses; {@link WalletSettingService} holds
 * every rule. Reads need {@code wallet.view}; every change is Super Admin only, because a setting changes what every
 * withdrawal costs.
 */
@Tag(name = "Wallet - Settings", description = "The wallet's settings: Minimum withdrawal, Free withdrawals per month "
        + "and Charge per extra withdrawal. Every setting follows the date: a change is scheduled from a future date "
        + "with a reason, and a withdrawal uses the values in force on the day it is requested (India time). Rule "
        + "problems come back as 422 `BUSINESS_RULE_VIOLATION` with one `fieldErrors` entry per problem (`reason`, "
        + "`effectiveFrom`, `value`).")
@RestController
@RequestMapping(ApiVersions.V1 + "/admin/wallet")
public class AdminWalletSettingController {

    private final WalletSettingService settingService;

    public AdminWalletSettingController(WalletSettingService settingService) {
        this.settingService = settingService;
    }

    @Operation(summary = "List the wallet settings", description = """
            **Permission:** `wallet.view`.

            For each setting in screen order (Minimum withdrawal, Free withdrawals per month, Charge per extra \
            withdrawal): the value in force on `asOf` (default: today, India time) with `inForce: true`, then the \
            changes scheduled after that date, nearest first, with `upcoming: true`. Each row also carries the \
            setting's label, unit (RUPEES or COUNT), the limits a change can take and what the setting is used for.""")
    @GetMapping("/settings")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<List<WalletSettingResponse>> list(
            @Parameter(description = "Show the values in force on this date (default today, India time).")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return ApiResponse.ok(settingService.list(asOf).stream().map(WalletSettingResponse::from).toList());
    }

    @Operation(summary = "One wallet setting's history", description = """
            **Permission:** `wallet.view`.

            Every value the setting ever had or will have, newest date first, cancelled changes included \
            (`status: CANCELLED`, with `cancelledBy` and `cancelledAt`), with who made each change, when and why. \
            `inForce` and `upcoming` are as of today.""")
    @Parameter(name = "key", description = "The setting, e.g. `MIN_WITHDRAWAL_AMOUNT`.")
    @GetMapping("/settings/{key}/history")
    @PreAuthorize("@authz.has('wallet.view')")
    public ApiResponse<List<WalletSettingResponse>> history(@PathVariable WalletSettingKey key) {
        return ApiResponse.ok(settingService.history(key).stream().map(WalletSettingResponse::from).toList());
    }

    @Operation(summary = "Schedule a change", description = """
            **Permission:** Super Admin only.

            The setting becomes `value` from `effectiveFrom`; until then the value in force stays, and a withdrawal \
            always uses the values of the day it is requested. Rules: a reason; a future date (from tomorrow, India \
            time); the value fits the setting (Minimum withdrawal ₹0.01 to ₹1,00,000.00, Charge per extra \
            withdrawal ₹0.00 to ₹10,000.00, both with at most 2 decimals; Free withdrawals per month a whole \
            number 0 to 100); one change per date (cancel the scheduled one first); not the value already in force \
            on that date. Every problem comes back at once as a 422 with one `fieldErrors` entry each.""")
    @PostMapping("/settings")
    @PreAuthorize("@authz.isSuperAdmin()")
    public ApiResponse<WalletSettingChangeResponse> schedule(
            @Valid @RequestBody ScheduleWalletSettingChangeRequest request) {
        return ApiResponse.ok(WalletSettingChangeResponse.from(settingService.schedule(request.toCommand())));
    }

    @Operation(summary = "Cancel a future change", description = """
            **Permission:** Super Admin only.

            Only a change whose date is still ahead. It is kept with `status: CANCELLED` (history) and its date is \
            free again. A value already in force can't be cancelled (422): schedule a new change instead. Later \
            changes of the same setting come back in `warnings` to check. 404 for an unknown id.""")
    @Parameter(name = "id", description = "The change's id (`id` of a row with `upcoming: true`).")
    @DeleteMapping("/settings/{id}")
    @PreAuthorize("@authz.isSuperAdmin()")
    public ApiResponse<WalletSettingChangeResponse> cancel(@PathVariable UUID id) {
        return ApiResponse.ok(WalletSettingChangeResponse.from(settingService.cancel(id)));
    }
}
