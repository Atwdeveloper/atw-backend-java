package in.anytimework.atwbackend.wallet.domain;

/**
 * How a withdrawal's money reaches the bank (wallet v1; {@code wallet_withdrawal.payout_method}, V99). In v1 finance
 * pays every withdrawal by hand in the bank portal and records the UTR. A payout provider will add its own value
 * later; the manual actions stay as the fallback.
 *
 * <p><b>Stored contract.</b> The names are saved in {@code wallet_withdrawal.payout_method} (its CHECK names them):
 * never rename a value without migrating the rows.</p>
 */
public enum PayoutMethod {

    /** Finance pays it by hand in the bank portal. */
    MANUAL
}
