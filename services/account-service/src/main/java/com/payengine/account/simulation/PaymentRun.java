package com.payengine.account.simulation;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import com.payengine.account.correlation.CorrelationId;
import com.payengine.account.demo.DemoLabs;
import com.payengine.account.demo.DemoServices;
import com.payengine.account.simulation.LabAccounts.Accounts;
import com.payengine.account.simulation.LabServices.Alert;
import com.payengine.account.simulation.LabServices.PaymentOrder;
import com.payengine.account.simulation.LabServices.Sent;
import com.payengine.account.simulation.LabServices.StatusChange;
import com.payengine.account.simulation.SimulationEvidence.Balances;
import com.payengine.account.simulation.SimulationEvidence.LedgerRecord;
import com.payengine.account.simulation.SimulationEvidence.PaymentRecord;
import com.payengine.workspace.WorkspaceContext;

import org.springframework.stereotype.Component;

/** What the scenarios with payments have in common: two new accounts, real requests and real records. */
final class PaymentRun {

    static final String INITIAL = "Before";

    static final String FINAL = "After";

    private static final String PAYMENT_SERVICE = "Payment Service";

    private static final String LEDGER_SERVICE = "Ledger Service";

    /** Nothing happens to such a payment any more unless somebody asks for it. */
    private static final Set<String> SETTLED = Set.of("COMPLETED", "REJECTED", "FAILED", "REFUNDED", "MANUAL_REVIEW",
            "FRAUD_REVIEW");

    /** The payment service continues these by itself, which takes some seconds. */
    private static final Set<String> RECOVERING = Set.of("RETRY_SCHEDULED", "PENDING_CONFIRMATION");

    private final Execution run;

    private final Support support;

    private Accounts accounts;

    private PaymentRun(Execution run, Support support) {
        this.run = run;
        this.support = support;
    }

    /** Opens and funds the accounts, and records what they have. After that, payments can begin. */
    static PaymentRun prepare(Execution run, Support support) {
        PaymentRun payments = new PaymentRun(run, support);
        payments.prepare();
        run.enter(SimulationStatus.RUNNING);
        return payments;
    }

    private void prepare() {
        run.enter(SimulationStatus.PREPARING);
        SimulationDefinition definition = run.definition();
        run.once("reservation", Boolean.class, () -> {
            support.services().reserve(run.id(), definition.payments());
            return true;
        }, null);
        support.labs().register();
        accounts = run.once("accounts", Accounts.class, () -> run.inLab(() -> support.accounts().open(run.id())),
                opened -> SimulationStep.now("Accounts opened", "Two new accounts that only this simulation uses"));
        run.use(accounts);
        run.once("funding", Boolean.class, () -> run.inLab(() -> {
            fund(definition.initialBalance());
            return true;
        }), done -> SimulationStep.now("Virtual balance deposited",
                Expectations.format(definition.initialBalance()) + " for the paying account"));
        capture(INITIAL);
    }

    private void fund(BigDecimal amount) {
        support.demo().openWallet(accounts.source().accountId());
        support.demo().openWallet(accounts.destination().accountId());
        UUID reference = UUID.nameUUIDFromBytes((run.id() + "deposit").getBytes(StandardCharsets.UTF_8));
        support.demo().deposit(key("deposit"), reference, accounts.source().accountId(), amount.toPlainString());
    }

    /** Asks the ledger for both balances, once for each moment. */
    Balances capture(String moment) {
        Balances observed = run.once("balances-" + moment, Balances.class, () -> run.inLab(() -> new Balances(moment,
                support.services().balance(accounts.source().accountId()),
                support.services().balance(accounts.destination().accountId()), Instant.now())),
                found -> new SimulationStep("Balances recorded: " + moment.toLowerCase(Locale.ROOT),
                        "Paying account " + Expectations.format(found.source()) + ", receiving account "
                                + Expectations.format(found.destination()), LEDGER_SERVICE, found.observedAt()));
        run.add(moment, observed);
        return observed;
    }

    /** A single payment. */
    UUID pay(ControlledFailure failure) {
        return send("payment", 1, number -> key("payment"), failure).getFirst().resourceId();
    }

    /** Several requests that start at the same moment. Their number is a constant of the scenario. */
    List<Sent> payTogether(int count, IntFunction<String> key) {
        return send("payments", count, key, null);
    }

    private List<Sent> send(String name, int count, IntFunction<String> key, ControlledFailure failure) {
        SentRequests sent = run.once(name, SentRequests.class, () -> new SentRequests(together(count, number -> {
            PaymentOrder order = new PaymentOrder(accounts.source().accountId(),
                    accounts.destination().accountId(), run.definition().amount(),
                    "Simulation: " + run.definition().title());
            return support.services().pay(number, key.apply(number), order, failure);
        })), outcome -> describe(outcome, count));
        run.add(sent.list().stream().map(Sent::request).toList());
        return sent.list();
    }

    private SimulationStep describe(SentRequests sent, int count) {
        Instant first = sent.list().stream().map(each -> each.request().sentAt()).min(Comparator.naturalOrder())
                .orElseThrow();
        String amount = Expectations.format(run.definition().amount());
        return new SimulationStep(count == 1 ? "Payment request sent" : count + " payment requests sent together",
                count == 1 ? amount : amount + " each", SimulationStep.LAB, first);
    }

    /** One thread for each request. None of them starts before all are ready. */
    private List<Sent> together(int count, IntFunction<Sent> request) {
        CountDownLatch ready = new CountDownLatch(count);
        String correlationId = CorrelationId.current();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Sent>> answers = IntStream.rangeClosed(1, count).mapToObj(number -> threads.submit(() -> {
                try (CorrelationId.Scope correlation = CorrelationId.use(correlationId);
                        WorkspaceContext.Scope workspace = WorkspaceContext.use(run.lab())) {
                    ready.countDown();
                    ready.await();
                    return request.apply(number);
                }
            })).toList();
            List<Sent> sent = new ArrayList<>();
            for (Future<Sent> answer : answers) {
                sent.add(answer.get());
            }
            return sent;
        }
        catch (ExecutionException ex) {
            // Without an answer, everything is sent again with the same keys.
            throw ex.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(ex.getCause());
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted", ex);
        }
    }

    /** The first request is the refund. The second repeats it, and the third asks for another one. */
    List<Sent> refundThreeTimes(UUID payment) {
        List<Sent> all = new ArrayList<>();
        String[] keys = {"refund", "refund", "another-refund"};
        String[] titles = {"Refund requested", "The same refund requested again", "Another refund requested"};
        for (int i = 0; i < keys.length; i++) {
            int number = i + 1;
            Sent sent = run.once("refund-request-" + number, Sent.class, () -> run.inLab(() ->
                    support.services().refund(number, key(keys[number - 1]), payment)), answer ->
                    new SimulationStep(titles[number - 1], answer.request().duplicate()
                            ? "Recognized as a repetition" : answer.request().code() == null ? "In full"
                                    : "Refused: " + answer.request().code(),
                            SimulationStep.LAB, answer.request().sentAt()));
            run.add(List.of(sent.request()));
            all.add(sent);
            // Otherwise the last request would meet a refund that is still being processed.
            awaitStatus(payment, "REFUNDED");
        }
        return all;
    }

    /** Waits until the payment service has finished with the payment, and shows every change on the way. */
    PaymentRecord awaitSettled(UUID payment) {
        return run.await("the payment service to finish the payment", () -> {
            PaymentRecord current = observe(payment);
            if (RECOVERING.contains(current.status())) {
                throw new NotYetException("the payment service to finish the payment");
            }
            return Optional.of(current).filter(found -> SETTLED.contains(found.status()));
        });
    }

    private void awaitStatus(UUID payment, String status) {
        run.await("the payment service to finish the refund",
                () -> Optional.of(observe(payment)).filter(found -> found.status().equals(status)));
    }

    private PaymentRecord observe(UUID payment) {
        return run.inLab(() -> {
            PaymentRecord current = support.services().payment(payment);
            List<StatusChange> history = support.services().history(payment);
            List<LedgerRecord> transactions = support.services().ledgerTransactions(accounts.source().accountId());
            return new Observation(current, history, transactions);
        }).show(run, payment);
    }

    /** Like {@link #awaitSettled}, but the timeline shows only how each of them ended. */
    List<PaymentRecord> awaitAllSettled(List<UUID> payments) {
        return run.await("the payment service to finish all payments", () -> {
            List<PaymentRecord> all = run.inLab(() -> payments.stream().map(support.services()::payment).toList());
            if (!all.stream().allMatch(payment -> SETTLED.contains(payment.status()))) {
                return Optional.empty();
            }
            for (PaymentRecord payment : all) {
                StatusChange last = run.inLab(() -> support.services().history(payment.id())).getLast();
                run.observe("outcome-" + payment.id(), new SimulationStep(title(last) + ": " + payment.reference(),
                        payment.failureCode() == null ? last.description() : payment.failureCode(), PAYMENT_SERVICE,
                        last.at()));
                run.add(payment);
            }
            return Optional.of(all);
        });
    }

    /** What the ledger has posted, from the entries of both accounts. */
    List<LedgerRecord> readLedger() {
        List<LedgerRecord> transactions = run.inLab(() -> {
            Map<UUID, LedgerRecord> found = new LinkedHashMap<>();
            for (UUID account : List.of(accounts.source().accountId(), accounts.destination().accountId())) {
                support.services().ledgerTransactions(account).forEach(each -> found.put(each.id(), each));
            }
            return found.values().stream().map(each -> each.type().equals("REVERSAL")
                    ? new LedgerRecord(each.id(), each.type(), each.amount(),
                            support.services().reversedBy(each.id()), each.createdAt()) : each)
                    .sorted(Comparator.comparing(LedgerRecord::createdAt)).toList();
        });
        transactions.forEach(each -> show(run, each));
        run.addLedger(transactions);
        return transactions;
    }

    /** Found by the paying account, so a payment that no answer has mentioned is found as well. */
    List<UUID> findPayments() {
        return run.inLab(() -> support.services().paymentsFrom(accounts.source().accountId()));
    }

    List<StatusChange> history(UUID payment) {
        return run.inLab(() -> support.services().history(payment));
    }

    /** The alert about a payment that was held or declined. It is stored with the decision. */
    Optional<Alert> findAlert(UUID payment) {
        Optional<Alert> alert = run.inLab(() -> support.services().alerts(payment)).stream().findFirst();
        alert.ifPresent(found -> run.observe("alert-" + payment, new SimulationStep("Fraud alert recorded",
                "Severity " + found.severity(), "Fraud Service", found.at())));
        return alert;
    }

    Accounts accounts() {
        return accounts;
    }

    LabServices services() {
        return support.services();
    }

    /** The same for every attempt, and different for every run. */
    String key(String name) {
        return "simulation-" + run.id() + "-" + name;
    }

    static long count(List<LedgerRecord> ledger, String type) {
        return ledger.stream().filter(transaction -> transaction.type().equals(type)).count();
    }

    private static void show(Execution run, LedgerRecord transaction) {
        boolean reversal = transaction.type().equals("REVERSAL");
        run.observe("ledger-" + transaction.id(), new SimulationStep(
                reversal ? "Ledger committed the reversal" : "Ledger committed the transfer",
                Expectations.format(transaction.amount()) + ", with one debit and one credit entry", LEDGER_SERVICE,
                transaction.createdAt()));
    }

    private static String title(StatusChange change) {
        return switch (change.to()) {
            case "INITIATED" -> "Payment stored";
            case "VALIDATING" -> "RETRY_SCHEDULED".equals(change.from()) ? "Payment tried again" : "Checks started";
            case "PROCESSING" -> "Checks passed, transfer requested";
            case "RETRY_SCHEDULED" -> "Retry scheduled";
            case "PENDING_CONFIRMATION" -> "Outcome unknown, payment waits for proof";
            case "COMPLETED" -> "Payment completed";
            case "REJECTED" -> "Payment rejected";
            case "FRAUD_REVIEW" -> "Payment held for review";
            case "REFUND_PENDING" -> "Refund started";
            case "REFUNDED" -> "Payment refunded";
            case "MANUAL_REVIEW" -> "Payment needs a manual review";
            case "FAILED" -> "Payment failed";
            default -> "Payment changed to " + change.to();
        };
    }

    private record Observation(PaymentRecord payment, List<StatusChange> history, List<LedgerRecord> ledger) {

        PaymentRecord show(Execution run, UUID id) {
            for (int i = 0; i < history.size(); i++) {
                StatusChange change = history.get(i);
                run.observe("history-" + id + "-" + i, new SimulationStep(title(change), change.description(),
                        PAYMENT_SERVICE, change.at()));
            }
            ledger.forEach(transaction -> PaymentRun.show(run, transaction));
            run.add(payment);
            return payment;
        }
    }

    /** A list on its own could not be read back with its type. */
    private record SentRequests(List<Sent> list) {
    }

    /** The parts that do not belong to one run. */
    @Component
    record Support(LabServices services, LabAccounts accounts, DemoServices demo, DemoLabs labs) {
    }
}
