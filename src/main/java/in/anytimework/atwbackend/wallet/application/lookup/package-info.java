/**
 * Public API of the wallet module (Spring Modulith named interface "api"). Other modules depend only on the types here,
 * never on the services behind the admin screens, which stay internal.
 *
 * <ul>
 *   <li><b>Withdrawal events</b> ({@link WithdrawalStatusChangedEvent}): published on every status change of a
 *       withdrawal, the first REQUESTED included (wallet v1, build spec D18). Nothing listens in v1; SMS and the worker
 *       app will.</li>
 * </ul>
 *
 * <p>The wallet itself reads payroll's {@code payroll.application.lookup.WorkerEarningsLookup}, the worker module's
 * {@code worker.application.lookup.WorkerLookupService} and identity's
 * {@code identity.application.lookup.AdminActorLookupService}. The direction is always wallet to those modules, never
 * the reverse.</p>
 *
 * <p>This is its own sub-package, rather than the whole {@code application} package being the named interface, for the
 * same reason as {@code payroll.application.lookup}: the services in {@code application} must stay public (the admin
 * controllers in a sibling package call them), yet other modules must not use them.</p>
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.wallet.application.lookup;
