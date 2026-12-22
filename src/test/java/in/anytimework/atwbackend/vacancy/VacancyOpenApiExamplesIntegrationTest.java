package in.anytimework.atwbackend.vacancy;

import in.anytimework.atwbackend.shared.api.ApiVersions;
import in.anytimework.atwbackend.vacancy.api.admin.dto.CreateVacancyRequest;
import in.anytimework.atwbackend.vacancy.api.admin.dto.UpdateVacancyRequest;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Swagger UI's request examples for Create and Update vacancy (step 1g). A trial is in days for Salary and in hours
 * for every other type, and a value in the other unit is refused, so a body built from the field examples (which
 * sends both) could never be accepted. Each operation therefore offers one example per unit. Each example is read
 * strictly into its request DTO (an unknown field fails) and passes Bean Validation, so a renamed field or a bad
 * value breaks this test, not a user trying the API.
 */
@SpringBootTest
@ActiveProfiles("test")
class VacancyOpenApiExamplesIntegrationTest {

    private static final String BASE = ApiVersions.V1 + "/admin/vacancies";

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private JsonMapper jsonMapper;
    @Autowired
    private Validator validator;

    @Test
    void createAndUpdate_offerOneRequestExamplePerTrialUnit_eachAValidBodyWithOnlyItsOwnUnit() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        String apiDocs = mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode paths = jsonMapper.readTree(apiDocs).path("paths");

        assertExamples(paths.path(BASE).path("post"), CreateVacancyRequest.class);
        assertExamples(paths.path(BASE + "/{id}").path("put"), UpdateVacancyRequest.class);
    }

    private void assertExamples(JsonNode operation, Class<?> requestType) {
        JsonNode content = operation.path("requestBody").path("content").path("application/json");
        assertThat(content.path("schema").path("$ref").asString()).endsWith("/" + requestType.getSimpleName());
        JsonNode examples = content.path("examples");
        List<String> names = new ArrayList<>(examples.propertyNames());
        assertThat(names).containsExactlyInAnyOrder("DAILY", "SALARY");

        JsonNode daily = body(examples.path("DAILY"));
        assertThat(daily.path("vacancyType").asString()).isEqualTo("DAILY");
        assertThat(daily.has("trialPeriodHours")).isTrue();
        assertThat(daily.has("trialPeriodDays")).as("a DAILY trial is in hours only").isFalse();

        JsonNode salary = body(examples.path("SALARY"));
        assertThat(salary.path("vacancyType").asString()).isEqualTo("SALARY");
        assertThat(salary.has("trialPeriodDays")).isTrue();
        assertThat(salary.has("trialPeriodHours")).as("a SALARY trial is in days only").isFalse();

        JsonMapper strict = jsonMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        for (JsonNode example : List.of(daily, salary)) {
            Object request = strict.treeToValue(example, requestType);
            assertThat(validator.validate(request)).as("%s example", requestType.getSimpleName()).isEmpty();
        }
    }

    /** An example's value: springdoc may hand it back as JSON or as the JSON text it was written as. */
    private JsonNode body(JsonNode example) {
        JsonNode value = example.path("value");
        return value.isString() ? jsonMapper.readTree(value.asString()) : value;
    }
}
