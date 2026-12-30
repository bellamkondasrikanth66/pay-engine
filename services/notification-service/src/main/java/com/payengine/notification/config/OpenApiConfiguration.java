package com.payengine.notification.config;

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

    private static final String NOTIFICATIONS = "/api/v1/notifications";

    @Bean
    OpenAPI notificationServiceApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("PayEngine Notification Service")
                        .description("Simulated notifications about payments and refunds. They are created from "
                                + "payment events only, and nothing is sent outside this system.")
                        .version("v1"))
                .components(new Components()
                        .addSchemas("Problem", problemSchema())
                        .addResponses("BadRequest", problem("The request is invalid", example(
                                400, "Invalid request", "One or more fields are invalid.",
                                "INVALID_NOTIFICATION_REQUEST")))
                        .addResponses("NotFound", problem("The notification does not exist", example(
                                404, "Notification not found",
                                "Notification 7c9e6679-7425-40de-944b-e07fc1f90ae7 was not found.",
                                "NOTIFICATION_NOT_FOUND")))
                        .addResponses("InternalError", problem("An unexpected error occurred", example(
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
                "instance", NOTIFICATIONS,
                "code", code,
                "timestamp", "2026-01-15T10:30:00Z");
    }
}
