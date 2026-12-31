package com.payengine.account.wallet;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty("payengine.wallet-provisioning.enabled")
class WalletProvisioningScheduler {

    private final WalletProvisioner provisioner;

    WalletProvisioningScheduler(WalletProvisioner provisioner) {
        this.provisioner = provisioner;
    }

    @Scheduled(fixedDelayString = "${payengine.wallet-provisioning.poll-interval}")
    void poll() {
        provisioner.provisionDueWallets();
    }
}
