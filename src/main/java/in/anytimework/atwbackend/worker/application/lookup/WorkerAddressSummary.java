package in.anytimework.atwbackend.worker.application.lookup;

/**
 * Cross-module-safe, display-resolved view of one of a worker's addresses - city/state as masterdata
 * names, never ids, so a consumer needs no masterdata lookup of its own. Same shape as
 * {@code worker.api.admin.dto.WorkerAddressView} (the worker module's own admin screen), kept as a
 * separate record here because that one is an API DTO, not part of this package's published contract.
 * Any field may be null: a worker's address is filled in progressively (see {@code WorkerAddress}).
 */
public record WorkerAddressSummary(String line1, String line2, String city, String state, String pincode) {
}
