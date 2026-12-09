package in.anytimework.atwbackend.worker.application.lookup;

/**
 * A worker's statutory identity numbers (UAN/ESIC), decrypted - read by the payroll module's ECR/ESIC
 * report (governing spec Sec 9.4, which needs the real numbers in its structured output) and by its
 * anomaly detector (which only cares whether each is present at all). Returned as the real values, not
 * masked: unlike the worker module's own HTTP response ({@code WorkerStatutoryDetailResponse}, masked
 * unless the caller holds {@code workers.kyc.view_sensitive}), this is a server-side cross-module read for an
 * equally admin-only, equally-permissioned consumer ({@code payroll.view_reports}/anomaly detection) -
 * masking is this module's own API-boundary concern, not a lookup-boundary one (same reasoning
 * {@code WorkerSummary}/{@code CompanySummary} already apply to their own plain fields).
 *
 * <p>Either field is {@code null} when that specific number is not on file - the natural "not present"
 * signal a caller like the anomaly detector reads directly, without a separate boolean.</p>
 */
public record WorkerStatutorySummary(String uanNumber, String esicNumber) {
}
