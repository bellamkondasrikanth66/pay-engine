package com.payengine.account.demo;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import com.payengine.account.demo.ServiceCalls.Service;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lab of the current workspace: a second workspace for its simulations. It is created for the
 * first of them, and {@link DemoCleaner} ends and removes it together with the visitor's own one.
 */
@Component
public class DemoLabs {

    private final JdbcClient jdbc;

    private final Workspaces workspaces;

    private final DemoServices services;

    DemoLabs(JdbcClient jdbc, Workspaces workspaces, DemoServices services) {
        this.jdbc = jdbc;
        this.workspaces = workspaces;
        this.services = services;
    }

    public Optional<UUID> find() {
        return jdbc.sql("SELECT lab_id FROM simulation_labs").query(UUID.class).optional();
    }

    /**
     * Has to be a part of the transaction that stores the first simulation and has checked that the
     * workspace is in use. So a workspace that ends later always knows its lab.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void request() {
        jdbc.sql("INSERT INTO simulation_labs (lab_id, created_at) VALUES (:lab, :now) "
                + "ON CONFLICT (workspace_id) DO NOTHING")
                .param("lab", UUID.randomUUID()).param("now", now(), Types.TIMESTAMP_WITH_TIMEZONE).update();
    }

    /** Tells every service about the lab, unless that has happened already. Can be repeated. */
    public void register() {
        UUID lab = find().orElseThrow();
        if (isRegistered()) {
            return;
        }
        if (!workspaces.register(lab)) {
            throw new DemoStepException("LAB_REMOVED");
        }
        for (Service service : Service.values()) {
            services.register(service, lab);
        }
        jdbc.sql("UPDATE simulation_labs SET registered_at = :now").param("now", now(), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /** Whether every service knows the lab. */
    public boolean isRegistered() {
        return jdbc.sql("SELECT registered_at IS NOT NULL FROM simulation_labs").query(Boolean.class).single();
    }

    /** Whether the visitor can still use the current workspace. */
    public boolean isVisitorPresent() {
        return workspaces.find(WorkspaceContext.current()) == Workspaces.State.ACTIVE;
    }

    private static OffsetDateTime now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
