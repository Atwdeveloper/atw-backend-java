package in.anytimework.atwbackend.wallet.domain;

/**
 * Lifecycle of one dated wallet setting row ({@code wallet_setting.status}, V99). Rows are never edited; only a future
 * one can be cancelled.
 *
 * <p><b>Stored contract.</b> The names are saved in {@code wallet_setting.status} (its CHECK and the one-live-value
 * index name them): never rename a value without migrating the rows.</p>
 */
public enum WalletSettingStatus {
    /** In force from its date (or scheduled, while the date is still ahead). */
    ACTIVE,
    /** A future change cancelled before its date. Kept for the history, never applied. */
    CANCELLED
}
