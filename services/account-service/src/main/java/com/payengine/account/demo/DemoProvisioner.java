package com.payengine.account.demo;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.payengine.account.account.AccountService;
import com.payengine.account.account.AccountType;
import com.payengine.account.account.CreateAccountRequest;
import com.payengine.account.account.Currency;
import com.payengine.account.correlation.CorrelationId;
import com.payengine.account.customer.CreateCustomerRequest;
import com.payengine.account.customer.CustomerService;
import com.payengine.account.demo.ServiceCalls.Service;
import com.payengine.observability.Spans;
import com.payengine.workspace.WorkspaceContext;
import com.payengine.workspace.Workspaces;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fills new workspaces with their first records. Nothing is written into another service's
 * database, and every step can be repeated. A workspace is only ready when all steps have
 * succeeded, so no visitor sees an incomplete one.
 */
@Component
class DemoProvisioner {

    private static final Logger log = LoggerFactory.getLogger(DemoProvisioner.class);

    private final DemoTasks tasks;

    private final DemoServices services;

    private final Workspaces workspaces;

    private final CustomerService customers;

    private final AccountService accounts;

    private final JdbcClient jdbc;

    private final TransactionTemplate transaction;

    private final DemoProperties demo;

    private final DemoMetrics metrics;

    private final Spans spans;

    DemoProvisioner(DemoTasks tasks, DemoServices services, Workspaces workspaces, CustomerService customers,
            AccountService accounts, JdbcClient jdbc, PlatformTransactionManager transactionManager,
            DemoProperties demo, DemoMetrics metrics, Spans spans) {
        this.tasks = tasks;
        this.services = services;
        this.workspaces = workspaces;
        this.customers = customers;
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.demo = demo;
        this.metrics = metrics;
        this.spans = spans;
    }

    /** @return false if no workspace is waiting */
    boolean prepareNext() {
        Optional<DemoTask> task = tasks.claimPreparation();
        task.ifPresent(this::prepare);
        return task.isPresent();
    }

    private void prepare(DemoTask task) {
        try (CorrelationId.Scope scope = CorrelationId.use(task.workspaceId().toString());
                WorkspaceContext.Scope workspace = WorkspaceContext.use(task.workspaceId());
                Spans.Scope span = spans.root("workspace.prepare")) {
            span.tag("attempt", task.attempt());
            try {
                if (carryOut(task)) {
                    metrics.prepared(task);
                    log.atInfo()
                            .addKeyValue("workspaceId", task.workspaceId())
                            .addKeyValue("attempt", task.attempt())
                            .addKeyValue("durationMs", Duration.between(task.createdAt(), Instant.now()).toMillis())
                            .log("Demo workspace is ready");
                }
            }
            catch (DemoStepException ex) {
                postpone(task, ex.code(), ex.getCause());
            }
            catch (RuntimeException ex) {
                postpone(task, "UNEXPECTED_ERROR", ex);
            }
        }
    }

    /** @return false if somebody else took over, or if the visitor has left */
    private boolean carryOut(DemoTask task) {
        DemoStage stage = task.stage();
        if (stage == DemoStage.REGISTRATION) {
            register(task.workspaceId());
            if (!tasks.advance(task, stage = DemoStage.ACCOUNTS)) {
                return false;
            }
        }
        if (stage == DemoStage.ACCOUNTS) {
            if (!openAccounts(task, stage = DemoStage.BALANCES)) {
                return false;
            }
        }
        if (stage == DemoStage.BALANCES) {
            deposit(task.workspaceId());
            if (!tasks.advance(task, stage = DemoStage.ACTIVITY)) {
                return false;
            }
        }
        if (stage == DemoStage.ACTIVITY) {
            pay();
            if (!tasks.advance(task, DemoStage.NOTIFICATIONS)) {
                return false;
            }
        }
        readNotifications();
        return tasks.ready(task);
    }

    private void postpone(DemoTask task, String error, Throwable cause) {
        boolean givenUp = Instant.now().isAfter(task.createdAt().plus(demo.provisioningTimeout()));
        if (givenUp) {
            if (tasks.fail(task, error)) {
                metrics.givenUp(task);
            }
        }
        else {
            tasks.prepareAgain(task, demo.retryDelay(), error);
        }
        // Events need a moment to arrive, which is not worth a warning.
        if (givenUp || !error.equals(DemoStepException.WAITING)) {
            log.atWarn()
                    .addKeyValue("workspaceId", task.workspaceId())
                    .addKeyValue("attempt", task.attempt())
                    .addKeyValue("reason", error)
                    .setCause(cause)
                    .log(givenUp ? "Demo workspace could not be prepared"
                            : "Demo workspace could not be prepared and will be tried again");
        }
    }

    private void register(UUID workspace) {
        if (!workspaces.register(workspace)) {
            throw new DemoStepException("WORKSPACE_REMOVED");
        }
        for (Service service : Service.values()) {
            services.register(service, workspace);
        }
    }

    /** One transaction for everything, including the progress, so that nothing can exist twice. */
    private boolean openAccounts(DemoTask task, DemoStage next) {
        return Boolean.TRUE.equals(transaction.execute(status -> {
            if (!tasks.advance(task, next)) {
                return false;
            }
            for (DemoContent.Person person : DemoContent.PEOPLE) {
                UUID customer = customers.create(
                        new CreateCustomerRequest(person.firstName(), person.lastName(), person.email())).id();
                person.balances().forEach(balance ->
                        accounts.create(new CreateAccountRequest(customer, balance.type(), Currency.USD)));
            }
            return true;
        }));
    }

    private void deposit(UUID workspace) {
        Map<String, UUID> ids = findAccounts();
        for (DemoContent.Person person : DemoContent.PEOPLE) {
            for (DemoContent.Balance balance : person.balances()) {
                String account = name(person.firstName(), balance.type());
                // The regular worker does this as well, but only the wallet that exists can be used now.
                services.openWallet(ids.get(account));
                if (balance.deposit() != null) {
                    String key = "demo-deposit-" + account;
                    UUID reference = UUID.nameUUIDFromBytes((workspace + key).getBytes(StandardCharsets.UTF_8));
                    services.deposit(key, reference, ids.get(account), balance.deposit());
                }
            }
        }
    }

    private void pay() {
        Map<String, UUID> ids = findAccounts();
        for (int i = 0; i < DemoContent.PAYMENTS.size(); i++) {
            DemoContent.Payment sample = DemoContent.PAYMENTS.get(i);
            String key = "demo-payment-" + (i + 1);
            JsonNode payment = services.pay(key, ids.get(name(sample.from(), AccountType.CHECKING)),
                    ids.get(name(sample.to(), sample.destination())), sample.amount(), sample.description());
            // It stays completed after its refund, which matters when this is a repetition.
            String outcome = payment.path("completedAt").isString() ? "COMPLETED"
                    : payment.path("status").asString("");
            if (!outcome.equals(sample.outcome())) {
                throw new DemoStepException("PAYMENT_" + (i + 1) + "_OUTCOME_DIFFERS");
            }
            if (sample.refundReason() != null) {
                JsonNode refund = services.refund("demo-refund-" + (i + 1),
                        UUID.fromString(payment.path("id").asString()), sample.refundReason());
                if (!refund.path("status").asString("").equals("COMPLETED")) {
                    throw new DemoStepException("REFUND_" + (i + 1) + "_OUTCOME_DIFFERS");
                }
            }
        }
    }

    private void readNotifications() {
        List<JsonNode> notifications = services.notifications();
        if (notifications.size() < DemoContent.NOTIFICATIONS) {
            throw new DemoStepException(DemoStepException.WAITING);
        }
        Set<String> unread = new HashSet<>(DemoContent.UNREAD);
        for (JsonNode notification : notifications) {
            boolean keepUnread = unread.remove(notification.path("type").asString());
            if (!keepUnread && !notification.path("readAt").isString()) {
                services.markAsRead(notification.path("id").asString());
            }
        }
    }

    /** Asks the database, because the accounts may have been opened by an earlier attempt. */
    private Map<String, UUID> findAccounts() {
        Map<String, UUID> ids = new HashMap<>();
        jdbc.sql("""
                SELECT customer.first_name, account.account_type, account.id
                FROM accounts account JOIN customers customer ON customer.id = account.customer_id
                """).query(row -> {
                    ids.put(name(row.getString("first_name"), AccountType.valueOf(row.getString("account_type"))),
                            row.getObject("id", UUID.class));
                });
        return ids;
    }

    private static String name(String firstName, AccountType type) {
        return firstName + "-" + type;
    }
}
