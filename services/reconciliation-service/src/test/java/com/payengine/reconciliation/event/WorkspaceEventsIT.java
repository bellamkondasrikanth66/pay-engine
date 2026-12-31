package com.payengine.reconciliation.event;

import java.util.UUID;

import com.payengine.reconciliation.support.EventStream;
import com.payengine.reconciliation.support.IntegrationTest;
import com.payengine.reconciliation.support.ReconciliationDatabase;
import com.payengine.reconciliation.support.TestEvent;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/** Kafka keeps events for days. A workspace may have ended when one of its events arrives. */
@IntegrationTest
class WorkspaceEventsIT {

    @Autowired
    private EventStream stream;

    @Autowired
    private ReconciliationDatabase database;

    @Autowired
    private Workspaces workspaces;

    @Autowired
    private ConsumerMetrics metrics;

    @Autowired
    private JdbcClient jdbc;

    private final UUID workspace = UUID.randomUUID();

    @AfterEach
    void forgetTheWorkspaces() {
        database.clear();
    }

    @Test
    void eventIsStoredInItsWorkspaceOnlyAndOnce() {
        workspaces.register(workspace);
        workspaces.register(UUID.randomUUID());
        TestEvent event = event(workspace);

        stream.publishAndAwait(event);
        stream.publishAndAwait(event);

        assertThat(count(workspace, event)).isEqualTo(1);
        assertThat(count(WorkspaceContext.DEVELOPMENT, event)).isZero();
        assertThat(inAllWorkspaces(event)).isEqualTo(1);
    }

    @Test
    void delayedEventStillReachesItsRetiredWorkspace() {
        UUID replacement = UUID.randomUUID();
        workspaces.register(workspace);
        workspaces.retire(workspace);
        workspaces.register(replacement);
        TestEvent event = event(workspace);

        stream.publishAndAwait(event);

        assertThat(count(workspace, event)).isEqualTo(1);
        assertThat(count(replacement, event)).as("after a reset").isZero();
    }

    @Test
    void eventOfARemovedWorkspaceIsDroppedAndCounted() {
        workspaces.register(workspace);
        TestEvent known = event(workspace);
        stream.publishAndAwait(known);
        workspaces.retire(workspace);
        assertThat(workspaces.purge(workspace)).isTrue();
        double before = metrics.obsolete(Source.PAYMENT).count();

        RecordMetadata repeated = stream.publishAndAwait(known);
        RecordMetadata late = stream.publishAndAwait(event(workspace));

        assertThat(metrics.obsolete(Source.PAYMENT).count()).isEqualTo(before + 2);
        assertThat(inAllWorkspaces(known)).isZero();
        assertThat(stream.deadLettersOf(repeated)).isEmpty();
        assertThat(stream.deadLettersOf(late)).isEmpty();
    }

    @Test
    void eventOfAnUnknownWorkspaceIsKeptAsideAndCanBeReplayed() {
        TestEvent event = event(workspace);

        RecordMetadata record = stream.publishAndAwait(event);

        assertThat(stream.deadLettersOf(record)).singleElement().satisfies(letter -> {
            assertThat(EventStream.headers(letter)).containsEntry("failure-reason", "UNKNOWN_WORKSPACE");
            assertThat(letter.value()).isEqualTo(event.bytes());
        });
        assertThat(inAllWorkspaces(event)).as("not given to anybody else").isZero();

        workspaces.register(workspace);
        stream.publishAndAwait(event);
        assertThat(count(workspace, event)).isEqualTo(1);
    }

    private static TestEvent event(UUID workspace) {
        return TestEvent.of("PAYMENT_COMPLETED").set("workspaceId", workspace);
    }

    private int count(UUID workspace, TestEvent event) {
        return database.asServiceIn(workspace).queryForObject(
                "SELECT count(*) FROM processed_events WHERE event_id = ?", Integer.class, event.id());
    }

    private int inAllWorkspaces(TestEvent event) {
        return WorkspaceContext.acrossAll(() -> jdbc.sql("SELECT count(*) FROM processed_events WHERE event_id = ?")
                .param(event.id()).query(Integer.class).single());
    }
}
