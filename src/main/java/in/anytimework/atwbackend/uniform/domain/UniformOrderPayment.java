package in.anytimework.atwbackend.uniform.domain;

import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * <strong>EXPLICITLY TEMPORARY WALLET STUB</strong> - the Wallet module (v1, 30 Dec 2026) reads only
 * payroll's RELEASED credits and its own withdrawals; it does not read these rows, so a uniform order still
 * moves no money (see {@code payroll.credit.domain.PayrollCreditStatus}). This row records what SHOULD
 * debit/refund the wallet once it reads uniform orders (requirement #9's "linked to a real wallet transaction with its own labeled transaction
 * type 'Uniform'") but moves NO real money and enforces NO balance-sufficiency check; admin approval is
 * the only control point on a paid order this phase. A later wallet phase's own migration/backfill is
 * expected to walk every row here (by {@code status}) and create the matching real wallet transactions
 * without this module's own order logic ever changing - see the implementation plan's "Explicitly out of
 * scope" section.
 *
 * <p>{@code transactionType} is a fixed {@code "UNIFORM"} literal - ready to match the real future
 * wallet's own transaction-type value once it exists. {@code walletTransactionId} is a bare,
 * NO-FOREIGN-KEY {@code UUID} column, reserved for when a real {@code wallet_transaction} table exists to
 * reference.</p>
 *
 * <p>Exists only for a PAID order ({@code UniformOrder#isPaid}) - a free order never creates one of these
 * rows at all (see {@code UniformOrderService#placeOrder}).</p>
 */
@Getter
@Entity
@Table(name = "uniform_order_payment")
public class UniformOrderPayment extends BaseEntity {

    @Column(name = "order_id", nullable = false, unique = true)
    private UUID orderId;

    @Column(name = "amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    @Column(name = "transaction_type", nullable = false, length = 20)
    private String transactionType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private UniformOrderPaymentStatus status;

    /** Reserved for a real future {@code wallet_transaction} row's id - deliberately no FK yet; see class Javadoc. */
    @Column(name = "wallet_transaction_id")
    private UUID walletTransactionId;

    protected UniformOrderPayment() {
        // required by JPA
    }

    public UniformOrderPayment(UUID orderId, BigDecimal amount) {
        this.orderId = orderId;
        this.amount = amount;
        this.transactionType = "UNIFORM";
        this.status = UniformOrderPaymentStatus.PENDING_WALLET_DEBIT;
    }

    public void markRefundPending() {
        this.status = UniformOrderPaymentStatus.REFUND_PENDING;
    }

    /** Called only by a future, not-yet-built Wallet module once it actually processes this refund - nothing in this phase calls it. */
    public void markRefunded(UUID walletTransactionId) {
        this.status = UniformOrderPaymentStatus.REFUNDED;
        this.walletTransactionId = walletTransactionId;
    }
}
