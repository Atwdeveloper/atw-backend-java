package in.anytimework.atwbackend.uniform.domain;

/**
 * Lifecycle of the WALLET-STUB row {@link UniformOrderPayment} represents - see that class's own Javadoc
 * for why this is a deliberately temporary mechanism. {@code PENDING_WALLET_DEBIT} is the only value
 * written for a brand-new paid order; {@code REFUND_PENDING} is written on cancellation (requirement #3's
 * "charge at placement, auto-refund on cancel" decision). {@code REFUNDED} is reserved for a future real
 * Wallet module to write once it actually processes a refund - no code in this phase ever sets it, since
 * no real money movement is possible yet; see {@code UniformOrderPayment#markRefunded}'s own Javadoc.
 */
public enum UniformOrderPaymentStatus {
    PENDING_WALLET_DEBIT,
    REFUND_PENDING,
    REFUNDED
}
