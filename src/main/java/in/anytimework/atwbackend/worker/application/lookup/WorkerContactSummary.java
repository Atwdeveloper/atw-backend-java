package in.anytimework.atwbackend.worker.application.lookup;

/**
 * A worker's contact details for another module that has a genuine need to reach or deliver to the
 * worker (first consumer: the uniform module's order detail, for dispatch). Deliberately a separate
 * record from {@link WorkerSummary} rather than extra fields on it - {@code WorkerSummary} is the
 * identity-only contract every other module consumes, and should not start carrying personal contact
 * data to callers that never asked for it.
 *
 * <p>Each address is {@code null} when no address of that type has been saved yet.
 * {@code email} is {@code null} when the worker has none on file; {@code mobileNumber} is always
 * present (NOT NULL on {@code worker}).</p>
 */
public record WorkerContactSummary(
        String mobileNumber,
        String email,
        WorkerAddressSummary currentAddress,
        WorkerAddressSummary permanentAddress
) {
}
