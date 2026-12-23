package in.anytimework.atwbackend.payroll.deduction.application;

import in.anytimework.atwbackend.payroll.deduction.domain.DeductionType;
import in.anytimework.atwbackend.payroll.deduction.domain.DeductionTypeRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The names of a set of deduction types in one query, for the screens that show worker deductions (the deduction
 * list, the credit detail, the earning calendar). Never one query per row.
 */
@Component
@Transactional(readOnly = true)
public class DeductionTypeNames {

    private final DeductionTypeRepository types;

    public DeductionTypeNames(DeductionTypeRepository types) {
        this.types = types;
    }

    /** id → name; an empty input runs no query. */
    public Map<UUID, String> of(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        return types.findAllById(ids.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(DeductionType::getId, DeductionType::getName));
    }
}
