package in.anytimework.atwbackend.worker.application.lookup;

import java.time.LocalDate;
import java.util.UUID;

/**
 * What payroll needs to know about a worker for each credit, read without decrypting anything: the date of birth (the
 * statutory age rules, e.g. EPS stops at 58) and whether a UAN / ESIC number is on file (the payroll anomaly worklist).
 *
 * @param dateOfBirth empty when the worker has none on file
 */
public record WorkerPayrollProfile(UUID workerId, LocalDate dateOfBirth, boolean hasUanNumber, boolean hasEsicNumber) {
}
