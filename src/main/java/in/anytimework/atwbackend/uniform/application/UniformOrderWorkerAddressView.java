package in.anytimework.atwbackend.uniform.application;

/**
 * One of the ordering worker's addresses as shown on an order's detail (city/state as names). Read live
 * from the worker's profile on every GET - NOT a snapshot taken at order time, so it reflects the
 * worker's address as it is now, even on an already-dispatched order.
 */
public record UniformOrderWorkerAddressView(String line1, String line2, String city, String state, String pincode) {
}
