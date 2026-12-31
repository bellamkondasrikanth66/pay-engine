package com.payengine.reconciliation.operation;

import java.util.UUID;

/**
 * What an operator asks for.
 *
 * @param targetId null if the action creates its target
 * @param parameters whatever else distinguishes this request from another one
 */
public record OperatorCommand(UUID actionId, Type type, UUID targetId, String parameters, String operator,
        String reason) {

    public enum Type {
        START_RUN,
        START_INVESTIGATION,
        ADD_NOTE,
        RECHECK_FINDING,
        ACKNOWLEDGE_EXCEPTION,
        CLASSIFY_TEST_ARTIFACT
    }
}
