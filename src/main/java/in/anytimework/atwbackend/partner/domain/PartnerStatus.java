package in.anytimework.atwbackend.partner.domain;

/**
 * A partner's approval lifecycle. The allowed moves (enforced in {@code PartnerStatusService}):
 *
 * <pre>
 * PENDING_APPROVAL ──approve──► ACTIVE ◄──reinstate── SUSPENDED
 *     │      ▲                    │ └──────suspend──────► │
 *  reject  resubmit           terminate               terminate
 *     ▼      │                    ▼                       ▼
 *   REJECTED ┘               TERMINATED (final) ◄─────────┘
 * </pre>
 *
 * <ul>
 *   <li>{@link #PENDING_APPROVAL} - registered by an admin, waiting for KYC verification and approval.</li>
 *   <li>{@link #ACTIVE} - approved; the only status that can onboard companies/workers (slice 3) and log in
 *       (slice 5). Approval requires verified KYC.</li>
 *   <li>{@link #SUSPENDED} - temporarily stopped; keeps existing links, gets no new ones.</li>
 *   <li>{@link #REJECTED} - not approved; can be resubmitted (back to PENDING_APPROVAL) after corrections.</li>
 *   <li>{@link #TERMINATED} - final. The record becomes read-only and the mobile number/email are freed.
 *       The partner is never deleted, because commission history will point at it.</li>
 * </ul>
 *
 * <p>Every name fits the {@code VARCHAR(30)} status columns.</p>
 */
public enum PartnerStatus {
    PENDING_APPROVAL,
    ACTIVE,
    SUSPENDED,
    REJECTED,
    TERMINATED
}
