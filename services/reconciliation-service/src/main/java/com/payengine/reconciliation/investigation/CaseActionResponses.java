package com.payengine.reconciliation.investigation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.payengine.reconciliation.operation.OperatorActionResponses;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

/** The responses that all actions on a case have in common. */
@ApiResponse(responseCode = "200", description = "The case in its current state. Repeating the same request changes "
        + "nothing")
@ApiResponse(responseCode = "404", ref = "NotFound")
@OperatorActionResponses
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@interface CaseActionResponses {
}
