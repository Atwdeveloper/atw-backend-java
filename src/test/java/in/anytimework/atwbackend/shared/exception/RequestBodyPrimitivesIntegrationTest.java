package in.anytimework.atwbackend.shared.exception;

import in.anytimework.atwbackend.attendance.leave.api.admin.dto.DecideLeaveRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreateBulkDeductionRequest;
import in.anytimework.atwbackend.payroll.api.admin.dto.CreateDeductionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The leave decision's {@code approved} and a deduction's {@code recurring} are primitive booleans. The application's
 * JSON mapper (the one Spring MVC reads request bodies with) can't read a body that leaves one out, and Spring answers
 * such an unreadable body with {@link GlobalExceptionHandler}'s 400 {@code MALFORMED_REQUEST}, so the API docs and
 * Swagger tell callers to always send the field (true or false). Pins that behaviour: if a mapper setting ever turned a
 * missing field into {@code false} again, an omitted {@code approved} would silently reject a leave.
 */
@SpringBootTest
@ActiveProfiles("test")
class RequestBodyPrimitivesIntegrationTest {

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void aLeaveDecisionThatLeavesOutApproved_cantBeRead() {
        assertThat(jsonMapper.readValue("{\"approved\":false}", DecideLeaveRequest.class).approved()).isFalse();

        assertThatThrownBy(() -> jsonMapper.readValue("{}", DecideLeaveRequest.class))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void aDeductionThatLeavesOutRecurring_cantBeRead() {
        String withRecurring = """
                {"companyId":"%s","workerId":"%s","deductionTypeId":"%s","amount":50.00,"recurring":false}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        assertThat(jsonMapper.readValue(withRecurring, CreateDeductionRequest.class).recurring()).isFalse();

        String withoutRecurring = withRecurring.replace(",\"recurring\":false", "");
        assertThat(withoutRecurring).doesNotContain("recurring");
        assertThatThrownBy(() -> jsonMapper.readValue(withoutRecurring, CreateDeductionRequest.class))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void aBulkDeductionThatLeavesOutRecurring_cantBeRead() {
        assertThatThrownBy(() -> jsonMapper.readValue("{}", CreateBulkDeductionRequest.class))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("recurring");
    }
}
