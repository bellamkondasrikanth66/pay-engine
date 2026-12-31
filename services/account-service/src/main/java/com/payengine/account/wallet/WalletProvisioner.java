package com.payengine.account.wallet;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import com.payengine.account.correlation.CorrelationId;
import com.payengine.workspace.WorkspaceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;

/**
 * Gets a wallet for every new account. A failed attempt is repeated without a limit, because an
 * account is of no use without its wallet, and because asking for one twice does no harm. Several
 * instances can run at once.
 */
@Component
class WalletProvisioner {

    private static final Logger log = LoggerFactory.getLogger(WalletProvisioner.class);

    private final WalletRequests requests;

    private final LedgerClient ledger;

    private final WalletProvisioningProperties provisioning;

    WalletProvisioner(WalletRequests requests, LedgerClient ledger, WalletProvisioningProperties provisioning) {
        this.requests = requests;
        this.ledger = ledger;
        this.provisioning = provisioning;
    }

    /** Claims one at a time, so that a lease never runs out while its request waits in a queue. */
    void provisionDueWallets() {
        for (int taken = 0; taken < provisioning.batchSize(); taken++) {
            Optional<WalletRequest> request = requests.claimNext();
            if (request.isEmpty()) {
                return;
            }
            provision(request.get());
        }
    }

    private void provision(WalletRequest request) {
        try (CorrelationId.Scope scope = CorrelationId.use(request.correlationId());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(request.workspaceId())) {
            try {
                ledger.openWallet(request.accountId());
            }
            catch (WalletNotConfirmedException ex) {
                Duration delay = provisioning.delayAfter(request.attempt(), ThreadLocalRandom.current().nextDouble());
                requests.retryAfter(request, delay, ex.code());
                log.atWarn()
                        .addKeyValue("accountId", request.accountId())
                        .addKeyValue("attempt", request.attempt())
                        .addKeyValue("reason", ex.code())
                        .addKeyValue("retryInMs", delay.toMillis())
                        .setCause(ex.getCause())
                        .log("Wallet could not be opened and will be tried again");
                return;
            }
            requests.complete(request);
            log.atInfo()
                    .addKeyValue("accountId", request.accountId())
                    .addKeyValue("attempt", request.attempt())
                    .log("Wallet opened");
        }
    }
}
