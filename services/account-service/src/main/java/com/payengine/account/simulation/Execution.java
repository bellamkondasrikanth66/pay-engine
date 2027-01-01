package com.payengine.account.simulation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

import com.payengine.account.demo.DemoLabs;
import com.payengine.account.simulation.LabAccounts.Accounts;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;
import com.payengine.account.simulation.SimulationEvidence.SentRequest;
import com.payengine.workspace.WorkspaceContext;
import tools.jackson.databind.JsonNode;

/**
 * One worker's attempt to execute a run. A scenario always starts from the beginning. Actions that
 * an earlier attempt has recorded are not repeated, and their recorded outcome is used instead.
 */
final class Execution {

    private static final long POLL_MILLIS = 250;

    private final SimulationTask task;

    private final SimulationDefinition definition;

    private final SimulationTasks tasks;

    private final DemoLabs labs;

    private final UUID lab;

    private final Map<String, JsonNode> outcomes;

    private final Instant patienceEnds;

    private final Instant deadline;

    private final Expectations expectations = new Expectations();

    private final Map<String, Balances> balances = new LinkedHashMap<>();

    private final List<SentRequest> requests = new ArrayList<>();

    private final Map<UUID, PaymentRecord> payments = new LinkedHashMap<>();

    private final List<String> notes = new ArrayList<>();

    private List<LedgerRecord> ledger = List.of();

    private Accounts accounts;

    private SimulationEvidence saved;

    private SimulationStatus status;

    private String waitingFor;

    Execution(SimulationTask task, SimulationDefinition definition, SimulationTasks tasks, DemoLabs labs, UUID lab,
            SimulationProperties simulations) {
        this.task = task;
        this.definition = definition;
        this.tasks = tasks;
        this.labs = labs;
        this.lab = lab;
        this.outcomes = tasks.findOutcomes(task);
        // A run that waits already is only looked at, so that it does not keep its worker busy.
        this.patienceEnds = task.status() == SimulationStatus.PENDING_RECOVERY ? Instant.MIN
                : Instant.now().plus(simulations.patience());
        this.deadline = task.createdAt().plus(simulations.timeout());
        this.status = task.status();
        this.waitingFor = task.waitingFor();
    }

    UUID id() {
        return task.id();
    }

    SimulationDefinition definition() {
        return definition;
    }

    SimulationStatus status() {
        return status;
    }

    /** Begins the next phase. A continued run passes the earlier ones again, which changes nothing. */
    void enter(SimulationStatus next) {
        if (status == SimulationStatus.PENDING_RECOVERY && next == SimulationStatus.VERIFYING) {
            change(SimulationStatus.RUNNING);
        }
        if (status != SimulationStatus.PENDING_RECOVERY && status.ordinal() < next.ordinal()) {
            change(next);
        }
    }

    private void change(SimulationStatus next) {
        if (!status.next().contains(next)) {
            throw new IllegalStateException("A simulation cannot change from " + status + " to " + next);
        }
        tasks.changeStatus(task, next, null);
        status = next;
        waitingFor = null;
    }

    /** Uses the lab instead of the visitor's own workspace. */
    <T> T inLab(Supplier<T> action) {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(lab)) {
            return action.get();
        }
    }

    UUID lab() {
        return lab;
    }

    /** Whether the lab has been used. Otherwise the other services may not even know it. */
    boolean hasLabRecords() {
        return labs.isRegistered();
    }

    /**
     * Does something that changes records, and remembers its outcome. If this process stops in
     * between, the action is repeated, so it has to use keys that depend on the run only.
     *
     * @param describe what the timeline shows, or null if it is of no interest there
     */
    <T> T once(String name, Class<T> type, Supplier<T> action, Function<T, SimulationStep> describe) {
        JsonNode known = outcomes.get(name);
        if (known != null) {
            return tasks.read(known, type);
        }
        // Nothing new begins for somebody who has left.
        if (!labs.isVisitorPresent()) {
            throw new SimulationEndedException(SimulationProblem.WORKSPACE_ENDED);
        }
        T outcome = action.get();
        outcomes.put(name, tasks.record(task, name, describe == null ? null : describe.apply(outcome), outcome));
        return outcome;
    }

    /** Shows something that a service has reported. */
    void observe(String name, SimulationStep step) {
        if (!outcomes.containsKey(name)) {
            outcomes.put(name, tasks.record(task, name, step, null));
        }
    }

    /**
     * Waits a moment for a result, and otherwise lets the run wait without a worker.
     *
     * @param what  in words for the visitor
     * @param probe asks the services again each time. It can also decide that waiting here is pointless
     */
    <T> T await(String what, Supplier<Optional<T>> probe) {
        while (true) {
            Optional<T> result;
            boolean pointless = false;
            try {
                result = probe.get();
            }
            catch (NotYetException ex) {
                // The deadline below applies nevertheless.
                result = Optional.empty();
                pointless = true;
            }
            if (result.isPresent()) {
                if (status == SimulationStatus.PENDING_RECOVERY && what.equals(waitingFor)) {
                    change(SimulationStatus.RUNNING);
                }
                return result.get();
            }
            if (Instant.now().isAfter(deadline)) {
                throw new SimulationEndedException(SimulationProblem.TIMED_OUT);
            }
            if (!labs.isVisitorPresent()) {
                throw new SimulationEndedException(SimulationProblem.WORKSPACE_ENDED);
            }
            if (pointless || Instant.now().isAfter(patienceEnds)) {
                throw new NotYetException(what);
            }
            pause();
            tasks.renewLease(task);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(POLL_MILLIS);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", ex);
        }
    }

    void use(Accounts opened) {
        accounts = opened;
        save();
    }

    void add(String name, Balances observed) {
        balances.put(name, observed);
        save();
    }

    void add(List<SentRequest> sent) {
        requests.addAll(sent);
        save();
    }

    void add(PaymentRecord payment) {
        payments.put(payment.id(), payment);
        save();
    }

    void addLedger(List<LedgerRecord> transactions) {
        ledger = transactions;
        save();
    }

    void note(String text) {
        notes.add(text);
    }

    Expectations expect() {
        return expectations;
    }

    /** Stores what is known so far, so that the page can show it while the run continues. */
    private void save() {
        SimulationEvidence evidence = new SimulationEvidence(accounts == null ? null : accounts.source(),
                accounts == null ? null : accounts.destination(), List.copyOf(balances.values()), requests,
                List.copyOf(payments.values()), ledger, expectations.list(), notes);
        if (!evidence.equals(saved)) {
            tasks.saveEvidence(task, evidence);
            saved = evidence;
        }
    }

    /** Compares the expectations with the evidence. Everything must have been observed before. */
    SimulationStatus conclude() {
        save();
        return Expectations.judge(expectations.list());
    }
}
