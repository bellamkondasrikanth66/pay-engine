package com.payengine.payment.config;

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

    private static final String PAYMENTS = "/api/v1/payments";

    @Bean
    OpenAPI paymentServiceApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PayEngine Payment Service")
                        .description("Payments and full refunds with simulated money. A payment whose outcome "
                                + "is not known yet is reported as unfinished, never as failed.")
                        .version("v1"))
                .components(new Components()
                        .addSchemas("Problem", problemSchema())
                        .addSecuritySchemes("operator", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("basic").description("OPERATOR_NAME and OPERATOR_PASSWORD from .env"))
                        .addResponses("BadRequest", problem("The request is invalid and nothing was stored", example(
                                400, "Invalid amount", "The amount must be greater than zero.", "INVALID_AMOUNT")))
                        .addResponses("NotFound", problem("The payment or refund does not exist", example(
                                404, "Payment not found",
                                "Payment 7c9e6679-7425-40de-944b-e07fc1f90ae7 was not found.", "PAYMENT_NOT_FOUND")))
                        .addResponses("Unauthorized", problem("Valid operator credentials are required", example(
                                401, "Operator credentials required", "Valid operator credentials are required.",
                                "OPERATOR_CREDENTIALS_REQUIRED")))
                        .addResponses("Forbidden", problem(
                                "Operator mode is not enabled, or the request does not come directly from this "
                                        + "computer", example(
                                403, "Operator mode disabled", "Operator functions are not enabled in this service.",
                                "OPERATOR_MODE_DISABLED")))
                        .addResponses("ActionRefused", problem(
                                "The payment does not allow this action, or the action ID was used for another "
                                        + "request", example(
                                409, "Review not pending",
                                "This does not wait for such an action, or no longer does.", "REVIEW_NOT_PENDING")))
                        .addResponses("AccountNotFound", problem(
                                "The payment was stored and rejected because an account does not exist", example(
                                404, "Account not found",
                                "Account 7c9e6679-7425-40de-944b-e07fc1f90ae7 was not found.", "ACCOUNT_NOT_FOUND")))
                        .addResponses("Conflict", problem(
                                "The key was used for a different request, or the payment's status does not allow "
                                        + "this", example(
                                409, "Idempotency conflict",
                                "This idempotency key was already used for a different request.",
                                "IDEMPOTENCY_CONFLICT")))
                        .addResponses("Rejected", problem(
                                "A business rule refused the request and no money moved. If a payment or refund was "
                                        + "stored, the response contains it", example(
                                422, "Insufficient funds",
                                "The account does not have enough funds for this operation.",
                                "INSUFFICIENT_FUNDS")))
                        .addResponses("Failed", problem(
                                "A technical problem ended the payment or refund. No money moved, and trying again "
                                        + "requires a new key", example(
                                503, "Ledger service unavailable",
                                "The request could not be processed in time, so no money moved.",
                                "LEDGER_SERVICE_UNAVAILABLE")))
                        .addResponses("InternalError", problem(
                                "An unexpected error occurred. Repeat the request with the same key", example(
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
                "instance", PAYMENTS,
                "code", code,
                "timestamp", "2026-01-15T10:30:00Z");
    }
}
