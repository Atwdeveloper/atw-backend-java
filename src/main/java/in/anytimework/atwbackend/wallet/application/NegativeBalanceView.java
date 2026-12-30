package in.anytimework.atwbackend.wallet.application;

import in.anytimework.atwbackend.wallet.domain.NegativeBalance;
import in.anytimework.atwbackend.worker.application.lookup.WorkerSummary;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A worker below zero, as the list shows them (wallet v1, slice 3).
 *
 * @param workerCode  the worker's code; {@code null} for a deleted worker
 * @param workerName  the worker's full name; "Deleted worker" for a deleted worker (still payable)
 * @param available   their Available, read when the list was read: below zero
 * @param firstSeenAt when they were first found below zero
 * @param lastSource  what last reported them: a payroll credit type (for example {@code CORRECTION}),
 *                    {@code MONTH_RELEASE}, {@code EXIT_RELEASE} or {@code WALLET_CHECK}
 * @param updatedAt   when the amount or the source last changed
 */
public record NegativeBalanceView(UUID workerId, String workerCode, String workerName, BigDecimal available,
                                  Instant firstSeenAt, String lastSource, Instant updatedAt) {

    static NegativeBalanceView of(NegativeBalance row, WorkerSummary worker) {
        return new NegativeBalanceView(row.getWorkerId(), worker == null ? null : worker.workerCode(),
                worker == null ? WithdrawalService.DELETED_WORKER : worker.fullName(), row.getLastBalance(),
                row.getFirstSeenAt(),
                row.getLastSource(), row.getUpdatedAt());
    }
}
