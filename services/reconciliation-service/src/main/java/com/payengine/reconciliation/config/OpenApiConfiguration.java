package com.payengine.reconciliation.config;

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
import io.swagger.v3.oas.models.security.SecurityScheme;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE;

/** API metadata, plus the error responses that controllers refer to by name. */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfiguration {

    private static final String FINDINGS = "/api/v1/reconciliation/findings";

    @Bean
    OpenAPI reconciliationServiceApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PayEngine Reconciliation Service")
                        .description("Compares payments with the ledger, independently of the services that own them. "
                                + "It never changes a payment, a balance or a ledger transaction. All money is "
                                + "simulated.")
                        .version("v1"))
                .components(new Components()
                        .addSchemas("Problem", problemSchema())
                        .addSecuritySchemes("operator", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("basic").description("OPERATOR_NAME and OPERATOR_PASSWORD from .env"))
                        .addResponses("BadRequest", problem("The request is invalid and nothing was stored", example(
                                400, "Invalid request", "One or more fields are invalid.",
                                "INVALID_RECONCILIATION_REQUEST")))
                        .addResponses("NotFound", problem("The record does not exist", example(
                                404, "Finding not found",
                                "Finding 7c9e6679-7425-40de-944b-e07fc1f90ae7 was not found.", "FINDING_NOT_FOUND")))
                        .addResponses("Unauthorized", problem("Valid operator credentials are required", example(
                                401, "Operator credentials required", "Valid operator credentials are required.",
                                "OPERATOR_CREDENTIALS_REQUIRED")))
                        .addResponses("Forbidden", problem(
                                "Operator mode is not enabled, or the request does not come directly from this "
                                        + "computer", example(
                                403, "Operator mode disabled", "Operator functions are not enabled in this service.",
                                "OPERATOR_MODE_DISABLED")))
                        .addResponses("ActionRefused", problem(
                                "The current state does not allow this action, or the action ID was used for another "
                                        + "request", example(
                                409, "Run already active", "Another run is active. Wait for it to finish.",
                                "RUN_ALREADY_ACTIVE")))
                        .addResponses("Unavailable", problem(
                                "Another service did not answer, so nothing could be verified", example(
                                503, "Verification unavailable",
                                "LEDGER_SERVICE did not answer. This says nothing about the finding.",
                                "VERIFICATION_UNAVAILABLE")))
                        .addResponses("InternalError", problem(
                                "An unexpected error occurred", example(
                                500, "Internal server error", "An unexpected error occurred.", "INTERNAL_ERROR"))));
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

    private static Map<String, Object> example(int status, String title, String detail, String code) {
        return Map.of(
                "title", title,
                "status", status,
                "detail", detail,
                "instance", FINDINGS,
                "code", code,
                "timestamp", "2026-01-15T10:30:00Z");
    }
}
