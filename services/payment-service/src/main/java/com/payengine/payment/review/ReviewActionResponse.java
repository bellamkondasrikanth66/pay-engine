package com.payengine.payment.review;

import io.swagger.v3.oas.annotations.media.Schema;

record ReviewActionResponse(
        OperatorActionResponse action,
        @Schema(description = "The payment in its current state. An approval is no success: only COMPLETED means "
                + "that money moved") ReviewResponse review) {
}
