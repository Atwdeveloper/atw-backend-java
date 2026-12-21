package in.anytimework.atwbackend.payroll.deduction.domain;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.shared.persistence.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * A deduction type (plan §4.3, V71): Food, Accommodation, Travel, Custom… a list admins can grow without a code
 * change. Never deleted: a type no longer wanted is made Inactive, which stops NEW deductions from using it while the
 * existing ones keep applying.
 *
 * <p>{@link #needsApproval} is read once, when a worker deduction is created, and fixed on that deduction as its
 * approval status (step 1c decision U1). Changing it later never strands or unlocks deductions already made.</p>
 */
@Getter
@Entity
@Table(name = "deduction_type")
public class DeductionType extends BaseEntity {

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    /** What the worker sees on the payslip, e.g. {@code Other deduction} for Custom. */
    @Column(name = "payslip_name", nullable = false, length = 100)
    private String payslipName;

    /** Yes = a different admin must approve each deduction of this type before it is ever applied. */
    @Column(name = "needs_approval", nullable = false)
    private boolean needsApproval;

    /** Screen order: the seeds are 1-4, a new type goes last. */
    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ActiveStatus status;

    protected DeductionType() {
        // required by JPA
    }

    public DeductionType(String name, String payslipName, boolean needsApproval, int displayOrder) {
        this.name = name;
        this.payslipName = payslipName;
        this.needsApproval = needsApproval;
        this.displayOrder = displayOrder;
        this.status = ActiveStatus.ACTIVE;
    }

    /** A dumb setter: {@code DeductionTypeService} checks the name, the payslip name and who may switch approval off. */
    public void edit(String name, String payslipName, boolean needsApproval) {
        this.name = name;
        this.payslipName = payslipName;
        this.needsApproval = needsApproval;
    }

    public void changeStatus(ActiveStatus status) {
        this.status = status;
    }

    public boolean isActive() {
        return status == ActiveStatus.ACTIVE;
    }
}
