package com.payengine.workspace;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class WorkspaceContextTest {

    private final UUID workspace = UUID.randomUUID();

    private final UUID other = UUID.randomUUID();

    @AfterEach
    void endTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void nothingIsSelectedByDefault() {
        assertThat(WorkspaceContext.find()).isEmpty();
        assertThat(WorkspaceContext.databaseSetting()).isEmpty();
        assertThatIllegalStateException().isThrownBy(WorkspaceContext::current);
    }

    @Test
    void scopesEndWithThePreviousWorkspace() {
        try (WorkspaceContext.Scope outer = WorkspaceContext.use(workspace)) {
            try (WorkspaceContext.Scope inner = WorkspaceContext.use(other)) {
                assertThat(WorkspaceContext.current()).isEqualTo(other);
            }
            assertThat(WorkspaceContext.current()).isEqualTo(workspace);
        }
        assertThat(WorkspaceContext.find()).isEmpty();
    }

    @Test
    void otherThreadsDoNotInheritIt() {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            assertThat(CompletableFuture.supplyAsync(WorkspaceContext::find).join()).isEmpty();
        }
    }

    @Test
    void queriesAcrossAllWorkspacesBelongToNone() {
        String setting = WorkspaceContext.acrossAll(() -> {
            assertThat(WorkspaceContext.find()).isEmpty();
            return WorkspaceContext.databaseSetting();
        });

        assertThat(setting).isEqualTo("ALL");
        assertThat(WorkspaceContext.databaseSetting()).isEmpty();
    }

    @Test
    void itCannotChangeWithinATransaction() {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
            TransactionSynchronizationManager.setActualTransactionActive(true);

            assertThatIllegalStateException().isThrownBy(() -> WorkspaceContext.use(other));
            assertThatIllegalStateException().isThrownBy(() -> WorkspaceContext.acrossAll(() -> null));
            try (WorkspaceContext.Scope same = WorkspaceContext.use(workspace)) {
                assertThat(WorkspaceContext.current()).isEqualTo(workspace);
            }
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
