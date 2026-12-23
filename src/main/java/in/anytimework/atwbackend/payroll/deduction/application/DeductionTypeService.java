package in.anytimework.atwbackend.payroll.deduction.application;

import in.anytimework.atwbackend.payroll.deduction.domain.DeductionType;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionTypeRepository;
import in.anytimework.atwbackend.payroll.engine.PayText;
import in.anytimework.atwbackend.shared.api.ApiError;
import in.anytimework.atwbackend.shared.exception.BusinessRuleException;
import in.anytimework.atwbackend.shared.exception.ResourceNotFoundException;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Deduction Types (plan §4.3): list, add, edit, make Active or Inactive. Types are never deleted.
 *
 * <p><b>Flow:</b> {@code AdminDeductionTypeController} → this service → {@link DeductionTypeRepository} → PostgreSQL.
 * Adds and edits take one advisory lock, so the name check and the next display order see every other change.</p>
 *
 * <p><b>Maker-checker (step 1c decision U1).</b> Anyone with {@code payroll.deduction_type_manage} may add a type
 * that needs approval, rename one, change its payslip name or make it Inactive. Adding a type that needs NO approval,
 * or switching approval off on an existing type, is Super Admin only: otherwise one admin could switch Custom's
 * approval off, add an unchecked deduction and switch it back. The controller passes {@code actorIsSuperAdmin}; this
 * is the one rule here that depends on who is asking, because it depends on the type's current value.</p>
 */
@Service
@Transactional(readOnly = true)
public class DeductionTypeService {

    /** The advisory-lock key for adds and edits: the ASCII bytes of "DEDTYPES". */
    static final long WRITE_LOCK_KEY = 0x4445445459504553L;
    static final int NAME_MAX_LENGTH = 100;

    static final String NAME_REQUIRED = "Name is required.";
    static final String NEEDS_APPROVAL_REQUIRED = "Choose whether this type needs approval.";
    static final String NOT_FOUND = "Deduction type not found";

    private final DeductionTypeRepository types;

    public DeductionTypeService(DeductionTypeRepository types) {
        this.types = types;
    }

    /** Every type in screen order, or only those with {@code status} (e.g. ACTIVE for a picker). */
    public List<DeductionTypeView> list(ActiveStatus status) {
        List<DeductionType> rows = status == null ? types.findAllByOrderByDisplayOrderAscNameAsc()
                : types.findByStatusOrderByDisplayOrderAscNameAsc(status);
        return rows.stream().map(DeductionTypeService::toView).toList();
    }

    @Transactional
    public DeductionTypeChangeResult create(DeductionTypeCommand command, boolean actorIsSuperAdmin) {
        types.acquireWriteLock(WRITE_LOCK_KEY);
        Checked checked = check(command, null);
        if (!checked.needsApproval() && !actorIsSuperAdmin) {
            throw new AccessDeniedException("Only a Super Admin can add a deduction type that needs no approval.");
        }
        DeductionType type = types.save(new DeductionType(checked.name(), checked.payslipName(), checked.needsApproval(),
                types.maxDisplayOrder() + 1));
        return new DeductionTypeChangeResult(toView(type), "Added " + type.getName() + ". No code change needed.");
    }

    @Transactional
    public DeductionTypeChangeResult update(UUID id, DeductionTypeCommand command, boolean actorIsSuperAdmin) {
        types.acquireWriteLock(WRITE_LOCK_KEY);
        DeductionType type = findOrThrow(id);
        Checked checked = check(command, id);
        if (type.isNeedsApproval() && !checked.needsApproval() && !actorIsSuperAdmin) {
            throw new AccessDeniedException("Only a Super Admin can switch approval off for a deduction type.");
        }
        type.edit(checked.name(), checked.payslipName(), checked.needsApproval());
        type = types.save(type);
        return new DeductionTypeChangeResult(toView(type), "Saved " + type.getName()
                + ". Deductions already made keep the approval they started with.");
    }

    /** Explicit target state; asking for the state it already has changes nothing and says so. */
    @Transactional
    public DeductionTypeChangeResult changeStatus(UUID id, ActiveStatus status) {
        Objects.requireNonNull(status, "status");
        DeductionType type = findOrThrow(id);
        String message;
        if (type.getStatus() == status) {
            message = type.getName() + " is already " + label(status) + ".";
        } else {
            type.changeStatus(status);
            type = types.save(type);
            message = status == ActiveStatus.INACTIVE
                    ? type.getName() + " is now Inactive: new deductions can't use it; existing ones keep applying."
                    : type.getName() + " is Active again.";
        }
        return new DeductionTypeChangeResult(toView(type), message);
    }

    /**
     * The type a new worker deduction asks for: 404 when unknown, 422 when Inactive. Read once per request (a bulk
     * add reads it once for all its workers).
     */
    public UsableDeductionType requireUsable(UUID id) {
        DeductionType type = findOrThrow(id);
        if (!type.isActive()) {
            throw new BusinessRuleException("“" + type.getName() + "” is Inactive. Pick an active deduction type.",
                    List.of(new ApiError.FieldError("deductionTypeId",
                            "“" + type.getName() + "” is Inactive. Pick an active deduction type.")));
        }
        return new UsableDeductionType(type.getId(), type.getName(), type.isNeedsApproval());
    }

    // ================================================================================================== checks

    private record Checked(String name, String payslipName, boolean needsApproval) {
    }

    /** The mockup's rules ({@code mdtsave}): a name, unique ignoring capital letters and spaces; payslip name = name when blank. */
    private Checked check(DeductionTypeCommand command, UUID selfId) {
        String name = PayText.cleanName(command.name());
        String typedPayslipName = PayText.cleanName(command.payslipName());
        // Blank = the name; then only the name is checked, so one problem is never reported twice.
        String payslipName = typedPayslipName.isEmpty() ? name : typedPayslipName;
        List<ApiError.FieldError> problems = new ArrayList<>();
        if (name.isEmpty()) {
            problems.add(new ApiError.FieldError("name", NAME_REQUIRED));
        } else if (name.length() > NAME_MAX_LENGTH) {
            problems.add(new ApiError.FieldError("name", "Name can have at most " + NAME_MAX_LENGTH + " characters."));
        } else {
            String key = PayText.normalizeName(name);
            types.findAll().stream()
                    .filter(t -> !t.getId().equals(selfId) && PayText.normalizeName(t.getName()).equals(key))
                    .findFirst()
                    .ifPresent(t -> problems.add(new ApiError.FieldError("name",
                            "“" + name + "” already exists (names ignore capital letters and spaces).")));
        }
        if (typedPayslipName.length() > NAME_MAX_LENGTH) {
            problems.add(new ApiError.FieldError("payslipName",
                    "Payslip name can have at most " + NAME_MAX_LENGTH + " characters."));
        }
        if (command.needsApproval() == null) {
            problems.add(new ApiError.FieldError("needsApproval", NEEDS_APPROVAL_REQUIRED));
        }
        if (!problems.isEmpty()) {
            String message = problems.size() == 1 ? problems.get(0).message()
                    : "The change has " + problems.size() + " problems. Fix them and try again.";
            throw new BusinessRuleException(message, problems);
        }
        return new Checked(name, payslipName, command.needsApproval());
    }

    private DeductionType findOrThrow(UUID id) {
        return types.findById(id).orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
    }

    private static String label(ActiveStatus status) {
        return status == ActiveStatus.ACTIVE ? "Active" : "Inactive";
    }

    static DeductionTypeView toView(DeductionType t) {
        return new DeductionTypeView(t.getId(), t.getName(), t.getPayslipName(), t.isNeedsApproval(),
                t.getDisplayOrder(), t.getStatus(), t.getCreatedAt(), t.getUpdatedAt());
    }
}
