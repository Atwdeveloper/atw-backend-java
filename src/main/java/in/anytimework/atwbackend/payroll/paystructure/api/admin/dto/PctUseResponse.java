package in.anytimework.atwbackend.payroll.paystructure.api.admin.dto;

import in.anytimework.atwbackend.payroll.paystructure.application.PctUse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** The 100% check (rules §3.4): how much of the pay rate the inside rows use, and what the balance gets. */
public record PctUseResponse(
        @Schema(description = "Percent of the pay rate used inside (exact).", example = "81.665") BigDecimal used,
        @Schema(description = "What the balance row gets: 100 − used.", example = "18.335") BigDecimal balance,
        @Schema(description = "`used` is above 100 (never allowed to be saved).") boolean over,
        @Schema(nullable = true) UUID balanceComponentId,
        String balanceName,
        List<Row> rows,
        @Schema(description = "The bar text, e.g. `Used 81.665% · balance gets 18.335% (Conveyance Allowance)`.")
        String barText,
        String rowsText
) {
    /** One Breakup row: its share, the Included benefits loaded on it, and that load's share. */
    public record Row(UUID componentId, String name, BigDecimal pct, BigDecimal load, BigDecimal insideShare) {
    }

    public static PctUseResponse from(PctUse p) {
        return p == null ? null : new PctUseResponse(p.used(), p.balance(), p.over(), p.balanceComponentId(),
                p.balanceName(), p.rows().stream().map(r -> new Row(r.componentId(), r.name(), r.pct(), r.load(),
                r.insideShare())).toList(), p.barText(), p.rowsText());
    }
}
