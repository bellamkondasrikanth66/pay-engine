package com.payengine.workspace.access;

import java.util.Locale;

/** The programs that call other services. Each one has a secret of its own. */
public enum CallingService {
    API_GATEWAY, ACCOUNT_SERVICE, LEDGER_SERVICE, PAYMENT_SERVICE, RECONCILIATION_SERVICE;

    /** As it appears in {@code spring.application.name} and as the username of a request. */
    String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    String authority() {
        return "SERVICE_" + name();
    }
}
