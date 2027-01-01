package com.payengine.payment.payment;

import java.time.Duration;

import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.access.Callers;
import com.payengine.workspace.access.CallingService;

/**
 * A failure that one payment of the Simulation Lab meets, once and on its first attempt. It changes
 * neither the payment's rules nor its recovery, and it affects no other payment. Nobody else than
 * the account service can ask for one. See docs/adr/034-controlled-failures.md.
 */
public enum ControlledFailure {
    /** The ledger transfers the money, and this service then loses the answer. */
    LEDGER_RESPONSE_LOST,
    /** The ledger is not called at all. */
    LEDGER_UNAVAILABLE,
    /** The event about the completed payment is published later than usual. */
    NOTIFICATION_DELAYED;

    static final String HEADER = "X-Controlled-Failure";

    /** How long a delayed event is kept back. */
    public static final Duration DELAY = Duration.ofSeconds(5);

    static boolean isAllowed() {
        return Callers.is(CallingService.ACCOUNT_SERVICE)
                && !WorkspaceContext.current().equals(WorkspaceContext.DEVELOPMENT);
    }
}
