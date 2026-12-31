package com.payengine.account.demo;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

/** Every instance prepares a limited number of workspaces at once, which limits the load on all services. */
@Component
@EnableScheduling
@ConditionalOnProperty("payengine.demo.enabled")
class DemoScheduler implements SchedulingConfigurer {

    private final DemoProvisioner provisioner;

    private final DemoCleaner cleaner;

    private final DemoProperties demo;

    DemoScheduler(DemoProvisioner provisioner, DemoCleaner cleaner, DemoProperties demo) {
        this.provisioner = provisioner;
        this.cleaner = cleaner;
        this.demo = demo;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        for (int i = 0; i < demo.parallelProvisioning(); i++) {
            registrar.addFixedDelayTask(provisioner::prepareNext, demo.pollInterval());
        }
        registrar.addFixedDelayTask(cleaner::cleanUp, demo.pollInterval().multipliedBy(10));
    }
}
