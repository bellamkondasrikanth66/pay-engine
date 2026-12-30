package com.payengine.payment.review;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** The responses that all operator actions have in common. */
@ApiResponse(responseCode = "200", description = "The recorded action and the payment in its current state. "
        + "Repeating the same request returns the same action")
@ApiResponse(responseCode = "400", ref = "BadRequest")
@ApiResponse(responseCode = "401", ref = "Unauthorized")
@ApiResponse(responseCode = "403", ref = "Forbidden")
@ApiResponse(responseCode = "404", ref = "NotFound")
@ApiResponse(responseCode = "409", ref = "ActionRefused")
@ApiResponse(responseCode = "500", ref = "InternalError")
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface ReviewActionResponses {
}
