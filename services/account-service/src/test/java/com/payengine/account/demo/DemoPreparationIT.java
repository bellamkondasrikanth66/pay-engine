package com.payengine.account.demo;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.payengine.observability.Measurements;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.Workspaces.State;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.payengine.account.demo.DemoWorkspacesIT.key;
import static org.assertj.core.api.Assertions.assertThat;

/** How workspaces get their first records, and how they lose all of them again. */
@DemoTest
class DemoPreparationIT {

    private static final String REFUNDS = "/api/v1/payments/.*/refund";

    private static final String READ = "/api/v1/notifications/.*/read";

    @Autowired
    private DemoWorkspaces registry;

    @Autowired
    private DemoTasks tasks;

    @Autowired
    private DemoProvisioner provisioner;

    @Autowired
    private DemoCleaner cleaner;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WireMockServer server;

    @Autowired
    private Measurements measurements;

    private OtherServices others;

    @BeforeEach
    void startWithHealthyServices() {
        jdbc.update("DELETE FROM demo_workspaces");
        others = new OtherServices(server);
        others.work();
    }

    @Test
    void workspaceIsReadyWithAllOfItsRecords() {
        long prepared = measurements.timed("payengine.demo.preparation", "outcome", "READY");
        long customers = measurements.count("payengine.customers.created");
        UUID id = registry.launch(key()).id();

        assertThat(provisioner.prepareNext()).isTrue();

        assertThat(registry.get(id).status()).isEqualTo(DemoStatus.READY);
        assertThat(measurements.timed("payengine.demo.preparation", "outcome", "READY")).isEqualTo(prepared + 1);
        assertThat(measurements.count("payengine.customers.created")).isEqualTo(customers + 5);
        assertThat(measurements.gauge("payengine.demo.workspaces.active", "state", "READY")).isEqualTo(1);
        assertThat(count("customers", id)).isEqualTo(5);
        assertThat(count("accounts", id)).isEqualTo(7);
        assertThat(others.requests("PUT", OtherServices.WORKSPACES, id)).as("registrations").isEqualTo(5);
        assertThat(others.requests("POST", OtherServices.DEPOSITS, id)).isEqualTo(6);
        assertThat(others.requests("POST", OtherServices.PAYMENTS, id)).isEqualTo(8);
        assertThat(others.requests("POST", REFUNDS, id)).isEqualTo(1);
        assertThat(others.requests("PATCH", READ, id)).as("four stay unread").isEqualTo(11);
        assertThat(count("workspace_usage", id)).as("the visitor's allowance is untouched").isZero();
        assertThat(provisioner.prepareNext()).as("nothing else is waiting").isFalse();
    }

    @Test
    void balancesAreTheAgreedOnes() {
        assertThat(DemoContent.PEOPLE).extracting(person -> person.firstName() + " " + person.lastName() + " "
                + person.balances().stream().filter(balance -> balance.deposit() != null)
                        .map(balance -> new BigDecimal(balance.deposit()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add).toPlainString())
                .containsExactly("Alex Morgan 8000.00", "Sarah Mitchell 6000.00", "Daniel Carter 5000.00",
                        "Olivia Bennett 4000.00", "Ethan Brooks 2000.00");
    }

    @ParameterizedTest
    @ValueSource(strings = {OtherServices.WORKSPACES, OtherServices.DEPOSITS, OtherServices.PAYMENTS, REFUNDS,
            OtherServices.NOTIFICATIONS, READ})
    void failureIsContinuedWithoutDuplicates(String path) {
        UUID id = registry.launch(key()).id();
        for (ResponseDefinitionBuilder failure : List.of(aResponse().withStatus(503),
                aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER),
                aResponse().withStatus(200).withBody("not json"))) {
            others.work();
            others.fail(path, failure);
            assertThat(provisioner.prepareNext()).isTrue();
            assertThat(registry.get(id).status()).as("not shown before it is complete")
                    .isEqualTo(DemoStatus.PROVISIONING);
            makeDue(id);
        }
        others.work();

        provisioner.prepareNext();

        assertThat(registry.get(id).status()).isEqualTo(DemoStatus.READY);
        assertThat(count("customers", id)).isEqualTo(5);
        assertThat(count("accounts", id)).isEqualTo(7);
    }

    @Test
    void unexpectedOutcomeIsNotShownAsReady() {
        UUID id = registry.launch(key()).id();
        others.fail(OtherServices.PAYMENTS, OtherServices.json(422, "{\"status\": 422, \"payment\": "
                + "{\"id\": \"" + UUID.randomUUID() + "\", \"status\": \"REJECTED\", \"completedAt\": null}}"));

        provisioner.prepareNext();

        assertThat(registry.get(id).status()).isEqualTo(DemoStatus.PROVISIONING);
        assertThat(error(id)).isEqualTo("PAYMENT_1_OUTCOME_DIFFERS");
    }

    @Test
    void waitsForTheNotifications() {
        UUID id = registry.launch(key()).id();
        others.notificationsAre(14);
        provisioner.prepareNext();
        assertThat(registry.get(id).stage()).isEqualTo(DemoStage.NOTIFICATIONS);
        assertThat(others.requests("PATCH", READ, id)).isZero();

        others.notificationsAre(15);
        makeDue(id);
        provisioner.prepareNext();
        assertThat(registry.get(id).status()).isEqualTo(DemoStatus.READY);
        assertThat(others.requests("POST", OtherServices.PAYMENTS, id)).as("no stage is repeated").isEqualTo(8);
    }

    @Test
    void preparationIsGivenUpInTheEnd() {
        long failed = measurements.timed("payengine.demo.preparation", "outcome", "FAILED");
        UUID id = registry.launch(key()).id();
        others.fail(OtherServices.DEPOSITS, aResponse().withStatus(503));
        jdbc.update("UPDATE demo_workspaces SET created_at = created_at - INTERVAL '3 minutes' WHERE id = ?", id);

        provisioner.prepareNext();

        assertThat(registry.get(id).status()).isEqualTo(DemoStatus.FAILED);
        assertThat(error(id)).isEqualTo("LEDGER_HTTP_503");
        assertThat(measurements.timed("payengine.demo.preparation", "outcome", "FAILED")).isEqualTo(failed + 1);
        assertThat(provisioner.prepareNext()).isFalse();
        assertThat(registry.replace(id).status()).as("the visitor can try again").isEqualTo(DemoStatus.PROVISIONING);
    }

    /** For example, after a long pause of the whole process. */
    @Test
    void outdatedWorkerChangesNothing() {
        UUID id = registry.launch(key()).id();
        DemoTask outdated = tasks.claimPreparation().orElseThrow();
        assertThat(tasks.claimPreparation()).as("while the lease lasts").isEmpty();
        makeDue(id);
        DemoTask current = tasks.claimPreparation().orElseThrow();

        assertThat(tasks.advance(outdated, DemoStage.ACCOUNTS)).isFalse();
        assertThat(tasks.ready(outdated)).isFalse();
        assertThat(tasks.fail(outdated, "LATE")).isFalse();
        assertThat(tasks.advance(current, DemoStage.ACCOUNTS)).isTrue();

        registry.retire(id);
        assertThat(tasks.advance(current, DemoStage.BALANCES)).as("after the visitor has left").isFalse();
        assertThat(tasks.ready(current)).isFalse();
    }

    @Test
    void endedWorkspaceIsRemovedAfterItsRetention() {
        UUID id = prepared();
        UUID other = prepared();
        jdbc.update("UPDATE demo_workspaces SET expires_at = now() WHERE id = ?", id);

        cleaner.cleanUp();

        assertThat(others.requests("POST", OtherServices.WORKSPACES, id)).as("told to stop").isEqualTo(5);
        assertThat(others.requests("DELETE", OtherServices.WORKSPACES, id)).isZero();
        assertThat(workspaces.find(id)).isEqualTo(State.RETIRED);
        assertThat(count("accounts", id)).as("records are kept for now").isEqualTo(7);
        cleaner.cleanUp();
        assertThat(others.requests("DELETE", OtherServices.WORKSPACES, id)).isZero();

        openWallets(id);
        others.refuseToRemove();
        makeDue(id);
        cleaner.cleanUp();
        assertThat(error(id)).isEqualTo("PAYMENT_HAS_UNFINISHED_WORK");
        assertThat(count("accounts", id)).isEqualTo(7);

        others.work();
        makeDue(id);
        cleaner.cleanUp();
        assertThat(others.requests("DELETE", OtherServices.WORKSPACES, id)).isEqualTo(5);
        assertThat(workspaces.find(id)).isEqualTo(State.PURGED);
        assertThat(count("accounts", id)).isZero();
        assertThat(jdbc.queryForList("SELECT id FROM demo_workspaces", UUID.class)).containsExactly(other);
        assertThat(count("accounts", other)).isEqualTo(7);
        assertThat(registry.get(other).status()).isEqualTo(DemoStatus.READY);
    }

    @Test
    void retirementReachesAServiceThatWasNotAvailable() {
        UUID id = prepared();
        registry.retire(id);
        others.fail(OtherServices.WORKSPACES, aResponse().withStatus(503));
        cleaner.cleanUp();
        assertThat(error(id)).isEqualTo("PAYMENT_HTTP_503");

        others.work();
        makeDue(id);
        cleaner.cleanUp();
        assertThat(others.requests("POST", OtherServices.WORKSPACES, id)).isEqualTo(5);
        assertThat(error(id)).isNull();
    }

    private UUID prepared() {
        UUID id = registry.launch(key()).id();
        provisioner.prepareNext();
        return id;
    }

    private void openWallets(UUID workspace) {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            jdbc.update("UPDATE wallet_requests SET completed_at = now(), next_attempt_at = NULL");
        }
    }

    private void makeDue(UUID id) {
        jdbc.update("UPDATE demo_workspaces SET next_attempt_at = now() - INTERVAL '1 second' WHERE id = ?", id);
    }

    private String error(UUID id) {
        return jdbc.queryForObject("SELECT last_error FROM demo_workspaces WHERE id = ?", String.class, id);
    }

    private int count(String table, UUID workspace) {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        }
    }
}
