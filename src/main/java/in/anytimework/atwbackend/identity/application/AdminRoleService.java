package in.anytimework.atwbackend.identity.application;

import in.anytimework.atwbackend.identity.api.role.dto.CreateAdminRoleRequest;
import in.anytimework.atwbackend.identity.api.role.dto.AdminRoleResponse;
import in.anytimework.atwbackend.identity.api.role.dto.UpdateAdminRoleRequest;
import in.anytimework.atwbackend.identity.domain.AdminUser;
import in.anytimework.atwbackend.identity.domain.AdminUserRepository;
import in.anytimework.atwbackend.identity.domain.AdminPermission;
import in.anytimework.atwbackend.identity.domain.AdminPermissionRepository;
import in.anytimework.atwbackend.identity.domain.AdminRole;
import in.anytimework.atwbackend.identity.domain.AdminRoleRepository;
import in.anytimework.atwbackend.shared.api.PageResponse;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ConflictException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.exception.ValidationException;
import in.anytimework.atwbackend.shared.persistence.SortValidation;
import in.anytimework.atwbackend.shared.persistence.Specifications;
import in.anytimework.atwbackend.shared.security.jwt.CurrentAdmin;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * CRUD for roles and their permission sets. Authorization ({@code admin_roles.view/create/edit/delete})
 * is enforced at the controller via {@code @PreAuthorize}, matching how every other endpoint in
 * this module does it - this service assumes its caller is already authorized.
 */
@Service
public class AdminRoleService {

    /** Real, directly queryable scalar columns only - see {@link SortValidation}'s Javadoc for why. */
    private static final Set<String> ALLOWED_SORT = Set.of("name", "createdAt", "updatedAt");

    private final AdminRoleRepository roles;
    private final AdminPermissionRepository permissions;
    private final AdminUserRepository adminUsers;
    private final AdminAuditService audit;
    private final CurrentAdmin currentAdmin;
    private final PermissionEscalationGuard escalationGuard;
    private final RefreshTokenService refreshTokenService;

    public AdminRoleService(AdminRoleRepository roles, AdminPermissionRepository permissions, AdminUserRepository adminUsers,
                       AdminAuditService audit, CurrentAdmin currentAdmin, PermissionEscalationGuard escalationGuard,
                       RefreshTokenService refreshTokenService) {
        this.roles = roles;
        this.permissions = permissions;
        this.adminUsers = adminUsers;
        this.audit = audit;
        this.currentAdmin = currentAdmin;
        this.escalationGuard = escalationGuard;
        this.refreshTokenService = refreshTokenService;
    }

    /**
     * Paginated, filterable listing - returns {@link PageResponse}, **not** the flat {@code List}
     * this endpoint returned before. A deliberate, known breaking change to an existing response
     * shape: any caller still expecting a bare array must be updated to read {@code data.content}
     * instead. Follows {@code WorkerService}/{@code AdminStaffService}'s established
     * {@code Specification} + {@link SortValidation} pattern for consistency, even though only 4
     * roles exist today - the role count being small now doesn't change what "proper pagination,
     * search, and sort" as requested means.
     */
    @Transactional(readOnly = true)
    public PageResponse<AdminRoleResponse> list(String search, Boolean systemRole, Pageable pageable) {
        SortValidation.assertSortable(pageable, ALLOWED_SORT);
        List<Specification<AdminRole>> predicates = new ArrayList<>();
        if (StringUtils.hasText(search)) {
            predicates.add(AdminRoleSpecifications.matchesSearch(search));
        }
        if (systemRole != null) {
            predicates.add(AdminRoleSpecifications.isSystemRole(systemRole));
        }
        Page<AdminRole> page = roles.findAll(Specifications.allOf(predicates), pageable);
        return PageResponse.from(page.map(this::toDto));
    }

    @Transactional(readOnly = true)
    public AdminRoleResponse get(UUID id) {
        return toDto(findOrThrow(id));
    }

    @Transactional
    public AdminRoleResponse create(CreateAdminRoleRequest request, String ip, String userAgent) {
        if (roles.existsByName(request.name())) {
            throw new ConflictException("A role named '" + request.name() + "' already exists.");
        }
        // Resolve (validates the codes actually exist) before the escalation check below, so a
        // typo'd code reports as "unknown" rather than a confusing "you don't hold this [made-up]
        // permission" from the escalation guard.
        Set<AdminPermission> resolved = resolvePermissions(request.permissionCodes());
        // Not just defense for AdminStaffService's role-assignment guard: without this, someone holding
        // admin_roles.create/admin_roles.edit but not admin_staff.edit could define a role with permissions beyond
        // their own, then edit it onto an *already-assigned* role later with no new "assignment"
        // event for AdminStaffService to intercept - see PermissionEscalationGuard's Javadoc.
        escalationGuard.requireWithinOwnPermissions(codesOf(resolved));
        AdminRole role = new AdminRole(request.name(), request.description(), false);
        role.replacePermissions(resolved);
        role = roles.save(role);
        audit.record(currentAdmin.id().orElse(null), "ADMIN_ROLE_CREATED", role.getId().toString(), ip, userAgent);
        return toDto(role);
    }

    @Transactional
    public AdminRoleResponse update(UUID id, UpdateAdminRoleRequest request, String ip, String userAgent) {
        AdminRole role = findOrThrow(id);
        if (role.isSystemRole()) {
            throw new BusinessRuleException("System roles cannot be modified.");
        }
        if (roles.existsByNameAndIdNot(request.name(), id)) {
            throw new ConflictException("A role named '" + request.name() + "' already exists.");
        }
        Set<String> oldCodes = codesOf(role.getPermissions());
        Set<AdminPermission> resolved = resolvePermissions(request.permissionCodes());
        escalationGuard.requireWithinOwnPermissions(codesOf(resolved));
        boolean permissionsChanged = !codesOf(resolved).equals(oldCodes);
        role.rename(request.name(), request.description());
        role.replacePermissions(resolved);
        role = roles.save(role);
        if (permissionsChanged) {
            // A role's permissions taking effect only "eventually" (riding out a holder's up-to-15-minute
            // access token) is a real security gap for a permission REMOVAL - same reasoning as
            // AdminStaffService.update()'s per-admin bump+revoke on a role REASSIGNMENT, extended here to
            // "the role itself now grants something different", which can affect many admins at once.
            List<AdminUser> holders = adminUsers.findAllByRolesId(role.getId());
            if (!holders.isEmpty()) {
                holders.forEach(AdminUser::bumpSecurityVersion);
                adminUsers.saveAll(holders);
                refreshTokenService.revokeAllForAdmins(holders.stream().map(AdminUser::getId).toList());
            }
        }
        audit.record(currentAdmin.id().orElse(null), "ADMIN_ROLE_UPDATED", role.getId().toString(), ip, userAgent);
        return toDto(role);
    }

    @Transactional
    public void delete(UUID id, String ip, String userAgent) {
        AdminRole role = findOrThrow(id);
        if (role.isSystemRole()) {
            throw new BusinessRuleException("System roles cannot be deleted.");
        }
        long assignedCount = adminUsers.countByRolesId(id);
        if (assignedCount > 0) {
            throw new ConflictException("Cannot delete role: " + assignedCount
                    + " staff member(s) are currently assigned to it. Reassign them first.");
        }
        roles.delete(role);
        audit.record(currentAdmin.id().orElse(null), "ADMIN_ROLE_DELETED", id.toString(), ip, userAgent);
    }

    private Set<AdminPermission> resolvePermissions(List<String> codes) {
        if (codes.isEmpty()) {
            return new HashSet<>();
        }
        Set<String> requested = new HashSet<>(codes);
        List<AdminPermission> found = permissions.findAllByCodeIn(requested);
        if (found.size() != requested.size()) {
            Set<String> foundCodes = new HashSet<>();
            found.forEach(p -> foundCodes.add(p.getCode()));
            List<String> unknown = requested.stream().filter(code -> !foundCodes.contains(code)).toList();
            throw new ValidationException("Unknown permission code(s): " + String.join(", ", unknown));
        }
        return new HashSet<>(found);
    }

    private static Set<String> codesOf(Set<AdminPermission> permissions) {
        return permissions.stream().map(AdminPermission::getCode).collect(Collectors.toSet());
    }

    private AdminRole findOrThrow(UUID id) {
        return roles.findById(id).orElseThrow(() -> new ResourceNotFoundException("Role not found"));
    }

    private AdminRoleResponse toDto(AdminRole role) {
        List<String> codes = role.getPermissions().stream().map(AdminPermission::getCode).sorted().toList();
        return new AdminRoleResponse(role.getId(), role.getName(), role.getDescription(), role.isSystemRole(), codes);
    }
}
