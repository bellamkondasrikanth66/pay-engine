package com.payengine.payment.client;

/**
 * The result of one call.
 *
 * @param httpStatus null if there was no response
 * @param errorCode the other service's error code, or the reason this service gives
 * @param message an explanation that may be shown to clients
 * @param value present only if the call succeeded
 */
public record ServiceResult<T>(CallOutcome outcome, Integer httpStatus, String errorCode, String message, T value) {

    static <T> ServiceResult<T> succeeded(int httpStatus, T value) {
        return new ServiceResult<>(CallOutcome.SUCCEEDED, httpStatus, null, null, value);
    }

    public static <T> ServiceResult<T> unsuccessful(CallOutcome outcome, Integer httpStatus, String errorCode,
            String message) {
        return new ServiceResult<>(outcome, httpStatus, errorCode, message, null);
    }

    public boolean succeeded() {
        return outcome == CallOutcome.SUCCEEDED;
    }
}
