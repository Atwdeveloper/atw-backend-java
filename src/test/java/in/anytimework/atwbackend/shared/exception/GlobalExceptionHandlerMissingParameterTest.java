package in.anytimework.atwbackend.shared.exception;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A required query parameter left out gives 400 VALIDATION_ERROR naming it, not the catch-all 500 (payroll step 1b
 * review A2: {@code ?expectedRevision=} on the Pay Structure DELETEs, {@code ?vacancyType=} on form-rules). Runs the
 * real Spring MVC exception resolution against a one-endpoint controller, so it also proves the advice is consulted.
 */
class GlobalExceptionHandlerMissingParameterTest {

    @RestController
    static class ProbeController {
        @DeleteMapping("/probe")
        String discard(@RequestParam long expectedRevision) {
            return "discarded at " + expectedRevision;
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new ProbeController())
            .setControllerAdvice(new GlobalExceptionHandler(
                    Clock.fixed(Instant.parse("2026-12-21T10:00:00Z"), ZoneOffset.UTC)))
            .build();

    @Test
    void aMissingRequiredQueryParameter_is400_namingIt() throws Exception {
        mvc.perform(delete("/probe"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.message").value("Missing parameter 'expectedRevision'"));
    }

    @Test
    void withTheParameter_theEndpointAnswers() throws Exception {
        mvc.perform(delete("/probe").param("expectedRevision", "7"))
                .andExpect(status().isOk());
    }
}
