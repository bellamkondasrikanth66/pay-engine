package com.payengine.workspace;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The workspace that the current thread works for. Every database connection is told about it when
 * it is taken from the pool, and row-level security then hides all other workspaces. Without one,
 * the database shows nothing and accepts nothing.
 *
 * <p>Set it only from a source that can be trusted: an authenticated service, a stored record or a
 * validated event. It is never inherited by other threads.
 */
public final class WorkspaceContext {

    /**
     * Owns every record from before workspaces existed, and whatever is done locally for
     * development. No demo visitor ever gets it.
     */
    public static final UUID DEVELOPMENT = UUID.fromString("00000000-0000-0000-0000-00000000de00");

    private static final String NONE = "";

    /** Understood by the policies in the databases. */
    private static final String ALL = "ALL";

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private WorkspaceContext() {
    }

    /** @throws IllegalStateException if this thread does not work for one particular workspace */
    public static UUID current() {
        return find().orElseThrow(() -> new IllegalStateException("No workspace is set"));
    }

    public static Optional<UUID> find() {
        String current = databaseSetting();
        return current.equals(NONE) || current.equals(ALL) ? Optional.empty() : Optional.of(UUID.fromString(current));
    }

    /** Works for this workspace until the scope is closed, and then for the previous one again. */
    public static Scope use(UUID workspaceId) {
        return change(workspaceId.toString());
    }

    /**
     * For finding work that is due in any workspace, and for counting. Existing records of all
     * workspaces are visible, but nothing can be created. Whatever is found has to be processed
     * with {@link #use}.
     */
    public static <T> T acrossAll(Supplier<T> query) {
        try (Scope scope = change(ALL)) {
            return query.get();
        }
    }

    static String databaseSetting() {
        String current = CURRENT.get();
        return current == null ? NONE : current;
    }

    private static Scope change(String next) {
        String previous = databaseSetting();
        set(previous, next);
        return () -> set(next, previous);
    }

    private static void set(String from, String to) {
        // The connection of a running transaction would still belong to the old workspace.
        if (!from.equals(to) && TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The workspace cannot change within a transaction");
        }
        if (to.equals(NONE)) {
            CURRENT.remove();
        }
        else {
            CURRENT.set(to);
        }
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }
}
