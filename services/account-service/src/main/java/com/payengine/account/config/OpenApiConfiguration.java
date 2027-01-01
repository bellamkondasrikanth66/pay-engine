package com.payengine.account.config;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.DateTimeSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

/** API metadata, plus the error responses that controllers refer to by name. */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    private static final String CUSTOMERS = "/api/v1/customers";

    private static final String ACCOUNT = "/api/v1/accounts/7c9e6679-7425-40de-944b-e07fc1f90ae7";

    @Bean
    OpenAPI accountServiceApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PayEngine Account Service")
                        .description("Customers, account metadata and account status. "
                                + "Balances belong to the ledger service.")
                        .version("v1"))
                .components(new Components()
                        .addSchemas("Problem", problemSchema())
                        .addResponses("BadRequest", problem("The request is invalid", Map.of(
                                "title", "Validation failed",
                                "status", 400,
                                "detail", "One or more fields are invalid.",
                                "instance", CUSTOMERS,
                                "code", "VALIDATION_FAILED",
                                "timestamp", "2026-01-15T10:30:00Z",
                                "errors", List.of(Map.of(
                                        "field", "email",
                                        "message", "must be a well-formed email address")))))
                        .addResponses("NotFound", problem("The requested resource does not exist", example(
                                404, "Account not found",
                                "Account 7c9e6679-7425-40de-944b-e07fc1f90ae7 was not found.",
                                ACCOUNT, "ACCOUNT_NOT_FOUND")))
                        .addResponses("Conflict", problem(
                                "The request contradicts the current state, for example because the email address is taken", example(
                                409, "Duplicate email", "A customer with this email address already exists.",
                                CUSTOMERS, "DUPLICATE_EMAIL")))
                        .addResponses("Unavailable", problem("It cannot be done right now, and nothing has happened",
                                example(503, "Simulation not available",
                                        "Other visitors are running simulations right now. Please try again in a few "
                                                + "seconds.",
                                        "/api/v1/simulations/duplicate-payment/runs", "SIMULATION_CAPACITY_REACHED")))
                        .addResponses("InternalError", problem("An unexpected error occurred", example(
                                500, "Internal server error", "An unexpected error occurred.",
                                CUSTOMERS, "INTERNAL_ERROR"))));
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema()
                .description("Problem detail (RFC 9457)")
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema())
                .addProperty("instance", new StringSchema().description("Request path"))
                .addProperty("code", new StringSchema().description("Stable application error code"))
                .addProperty("timestamp", new DateTimeSchema())
                .addProperty("errors", new ArraySchema()
                        .description("Rejected fields; present only for validation errors")
                        .items(new ObjectSchema()
                                .addProperty("field", new StringSchema())
                                .addProperty("message", new StringSchema())))
                .required(List.of("title", "status", "detail", "instance", "code", "timestamp"));
    }

    private static ApiResponse problem(String description, Map<String, Object> example) {
        return new ApiResponse()
                .description(description)
                .content(new Content().addMediaType(APPLICATION_PROBLEM_JSON_VALUE, new MediaType()
                        .schema(new Schema<>().$ref("Problem"))
                        .example(example)));
    }

    private static Map<String, Object> example(int status, String title, String detail, String instance,
            String code) {
        return Map.of(
                "title", title,
                "status", status,
                "detail", detail,
                "instance", instance,
                "code", code,
                "timestamp", "2026-01-15T10:30:00Z");
    }
}
