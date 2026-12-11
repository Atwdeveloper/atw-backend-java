/**
 * Public API of the uniform module (Spring Modulith named interface "api"), declared from day one even
 * with zero current cross-module callers - this codebase's own established precedent (e.g.
 * {@code worker.application}/{@code identity.application}) of always marking a module's published surface
 * up front rather than retrofitting it once a consumer appears, after being bitten twice by the opposite.
 * The whole {@code application} package is marked (not a narrow {@code lookup} sub-package) - mirrors
 * {@code worker}/{@code identity}, since nothing yet calls into {@code uniform} cross-module and there is
 * no "keep admin-CRUD hidden, expose only a narrow read contract" tension to design around pre-emptively.
 */
@org.springframework.modulith.NamedInterface("api")
package in.anytimework.atwbackend.uniform.application;
