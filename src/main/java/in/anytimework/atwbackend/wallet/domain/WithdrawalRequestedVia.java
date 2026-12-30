package in.anytimework.atwbackend.wallet.domain;

/**
 * Who asked for a withdrawal (wallet v1; {@code wallet_withdrawal.requested_via}, V99). In v1 an admin asks on the
 * worker's behalf, because workers can't sign in yet. The worker app will add {@code WORKER_APP} and use the same
 * withdrawal service.
 *
 * <p><b>Stored contract.</b> The names are saved in {@code wallet_withdrawal.requested_via} (its CHECK names them):
 * never rename a value without migrating the rows.</p>
 */
public enum WithdrawalRequestedVia {

    /** An admin asked for it on the worker's behalf. {@code requested_by_admin_id} names the admin. */
    ADMIN
}
