package in.anytimework.atwbackend.wallet.api.admin.dto;

import in.anytimework.atwbackend.wallet.application.WalletSettingChangeResult;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "The change that was scheduled or cancelled, with the toast and anything to check.")
public record WalletSettingChangeResponse(
        @Schema(description = "The row scheduled or cancelled, as it now stands.") WalletSettingResponse setting,
        @Schema(description = "The toast.",
                example = "Minimum withdrawal changes to ₹100.00 from 01-Feb-2027. Until then the current value stays.")
        String message,
        @Schema(description = "Things to check; they never block.") List<String> warnings) {

    public static WalletSettingChangeResponse from(WalletSettingChangeResult result) {
        return new WalletSettingChangeResponse(WalletSettingResponse.from(result.setting()), result.message(),
                result.warnings());
    }
}
