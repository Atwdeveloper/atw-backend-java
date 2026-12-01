package in.anytimework.atwbackend.payroll.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.UUID;

public interface PayComponentRepository extends JpaRepository<PayComponent, UUID>, JpaSpecificationExecutor<PayComponent> {

    /** Matches the plain {@code UNIQUE(code)} constraint - see V49's migration comment. Not scoped to ACTIVE rows: unlike the effective-dated tables, a component's code is a permanent identity, never reused even once deactivated. */
    boolean existsByCode(String code);
}
