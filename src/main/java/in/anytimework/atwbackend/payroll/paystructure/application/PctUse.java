package in.anytimework.atwbackend.payroll.paystructure.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The result of THE 100% check (rules §3.4): how much of the pay rate the Breakup rows and the Included benefits on
 * them reserve, and what is left for the Balance of Pay Rate. Everything inside the rate is a %, so this can be
 * checked before any money is paid.
 *
 * <p>The numbers are exact {@link BigDecimal}s (every step is a multiplication or a ÷100), so {@code over} uses
 * {@code used.compareTo(100) > 0} with no tolerance. The texts are built here, on the server, so the browser never
 * formats rule numbers itself (cross-check §4.1).</p>
 *
 * @param used               the % of the rate reserved, each Included benefit counted at its upper limit
 * @param balance            {@code 100 − used}; negative when over 100%
 * @param over               {@code used > 100}: Save and Activate are blocked
 * @param balanceComponentId the balance row's id, or {@code null} when the version has none
 * @param balanceName        the balance row's current name, or {@code Balance of Pay Rate} when there is none
 * @param rows               one row per Active Breakup row except the balance, in calculation order
 * @param barText            the bar line, e.g. {@code Used 81.665% · balance gets 18.335% (Conveyance Allowance)}
 * @param rowsText           the section bar's second line, e.g.
 *                           {@code Basic Pay 50% + 6.665% for the Included benefits on it · House Rent Allowance 25%.
 *                           Included benefits count at their upper limit.}
 */
public record PctUse(BigDecimal used, BigDecimal balance, boolean over, UUID balanceComponentId, String balanceName,
                     List<Row> rows, String barText, String rowsText) {

    /**
     * One Breakup row's share.
     *
     * @param pct         the row's own % of the pay rate
     * @param load        the Included benefits on it, as a fraction (8.33% + 5% → 0.1333)
     * @param insideShare {@code pct × load}: the % those benefits reserve on this row
     */
    public record Row(UUID componentId, String name, BigDecimal pct, BigDecimal load, BigDecimal insideShare) {
    }

    public PctUse {
        Objects.requireNonNull(used, "used");
        Objects.requireNonNull(balance, "balance");
        rows = rows == null ? List.of() : List.copyOf(rows);
    }
}
