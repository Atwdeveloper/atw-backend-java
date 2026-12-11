package in.anytimework.atwbackend.payroll.application.lookup;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * The payroll-credit engine's own cross-module entry point - the narrow seam the attendance module's
 * sweep orchestrator ({@code attendance.application.PayrollCreditSweepService}) calls into, one working
 * day at a time, instead of this module ever reaching INTO vacancy/attendance itself (see
 * {@link PayrollIngestionRequest}'s own Javadoc for the full cycle-avoidance reasoning this interface
 * exists to satisfy).
 */
public interface PayrollCreditIngestionService {

    /**
     * The latest {@code creditDate} already on file for this assignment (any credit type) - lets the
     * orchestrator resume its day-by-day walk from the gap instead of re-scanning the whole assignment
     * history every sweep run (mirrors {@code AttendanceRepository#findLatestAttendanceDate}'s identical
     * "resume from the gap" reasoning). Empty for an assignment with no credits recorded at all yet.
     */
    Optional<LocalDate> latestCreditDate(UUID vacancyApplicationId);

    /**
     * Computes and persists the payroll credit(s) - the ordinary day/week-off/trial credit, plus a
     * separate overtime credit if {@code request} carries overtime minutes - for ONE assignment's ONE
     * working day. Idempotent: a credit already on file for this exact (assignment, date, credit type) is
     * left untouched, never recreated or overwritten - safe to call again for a day the orchestrator has
     * already processed.
     *
     * <p>The caller (the attendance module's own sweep orchestrator) is responsible for calling this ONLY
     * for a day it has already determined is "final" - not still pending approval, and (for an ordinary
     * {@code PRESENT} day) only once a check-out time is known. This method itself has no opinion on
     * attendance-approval workflow at all; it trusts {@code request} represents a settled fact.</p>
     */
    void ingestWorkingDay(PayrollIngestionRequest request);

    /**
     * Releases every currently-{@code HELD} credit for this assignment back to {@code OPEN} - called by the
     * sweep orchestrator once {@code attendance.application.AttendanceService#isTrialPassed} reports the
     * trial has passed (see {@code payroll.domain.PayrollCreditStatus#HELD}'s own Javadoc). A no-op (and
     * cheap) when no credit is currently held for this assignment - safe to call every sweep run.
     */
    void releaseHeldCredits(UUID vacancyApplicationId);

    /**
     * Forfeits every currently-{@code HELD} credit for this assignment - called by the sweep orchestrator
     * when the assignment has ended WITHOUT the trial ever passing (see {@code
     * payroll.domain.PayrollCreditStatus#FORFEITED}'s own Javadoc). A no-op (and cheap) when no credit is
     * currently held for this assignment - safe to call every sweep run.
     */
    void forfeitHeldCredits(UUID vacancyApplicationId);
}
