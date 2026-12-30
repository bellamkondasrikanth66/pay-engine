package com.payengine.notification.notification;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.notification.support.IntegrationTest;
import com.payengine.notification.support.MutableClock;
import com.payengine.notification.support.NotificationTestClient;
import com.payengine.notification.support.NotificationTestClient.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class NotificationApiIT {

    private static final String PATH = "/api/v1/notifications";

    @Autowired
    private NotificationTestClient api;

    @Autowired
    private NotificationService service;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MutableClock clock;

    private UUID account;

    private Instant start;

    @BeforeEach
    void useNewAccount() {
        account = UUID.randomUUID();
        clock.advance(Duration.ofHours(1));
        start = clock.instant();
    }

    @Test
    void returnsNotification() {
        notify(NotificationType.REFUND_RECEIVED);
        String id = list("").<List<String>>get("$.content[*].id").getFirst();

        Response notification = api.read(PATH + "/" + id).assertOk();

        assertThat(notification.<Map<String, Object>>get("$")).containsOnlyKeys("id", "eventId", "accountId",
                "paymentId", "refundId", "type", "channel", "title", "message", "status", "occurredAt", "createdAt",
                "readAt");
        assertThat(notification.<String>get("$.accountId")).isEqualTo(account.toString());
        assertThat(notification.<String>get("$.title")).isEqualTo("Refund received");
        assertThat(notification.<String>get("$.status")).isEqualTo("DELIVERED");
        assertThat(notification.<String>get("$.createdAt")).isEqualTo(start.toString());
        assertThat(notification.<Object>get("$.readAt")).isNull();
    }

    @Test
    void reportsUnknownNotification() {
        String unknown = UUID.randomUUID().toString();

        Response problem = api.read(PATH + "/" + unknown).assertProblem(404, "NOTIFICATION_NOT_FOUND");
        assertThat(problem.<String>get("$.detail")).isEqualTo("Notification " + unknown + " was not found.");
        assertThat(problem.<String>get("$.instance")).isEqualTo(PATH + "/" + unknown);
        api.markAsRead(unknown).assertProblem(404, "NOTIFICATION_NOT_FOUND");
    }

    @Test
    void marksAsReadOnce() {
        notify(NotificationType.PAYMENT_RECEIVED);
        String id = list("").<List<String>>get("$.content[*].id").getFirst();
        clock.advance(Duration.ofMinutes(5));
        String firstTime = clock.instant().toString();

        Response first = api.markAsRead(id).assertOk();
        clock.advance(Duration.ofMinutes(5));
        Response second = api.markAsRead(id).assertOk();

        assertThat(first.<String>get("$.status")).isEqualTo("READ");
        assertThat(first.<String>get("$.readAt")).isEqualTo(firstTime);
        assertThat(second.body()).isEqualTo(first.body());
        assertThat(api.read(PATH + "/" + id).body()).isEqualTo(first.body());
    }

    @Test
    void listsNewestFirstInStablePages() {
        for (int i = 0; i < 25; i++) {
            notify(NotificationType.PAYMENT_RECEIVED);
            // Some of them have the same time.
            clock.advance(Duration.ofSeconds(i % 3 == 0 ? 1 : 0));
        }

        Response firstPage = list("");
        List<String> all = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            all.addAll(list("?size=7&page=" + page).get("$.content[*].id"));
        }

        assertThat(firstPage.<Integer>get("$.size")).isEqualTo(20);
        assertThat(firstPage.<Integer>get("$.totalElements")).isEqualTo(25);
        assertThat(firstPage.<Integer>get("$.totalPages")).isEqualTo(2);
        assertThat(firstPage.<List<String>>get("$.content[*].createdAt").stream().map(Instant::parse).toList())
                .isSortedAccordingTo((a, b) -> b.compareTo(a));
        assertThat(all).hasSize(25).doesNotHaveDuplicates();
        assertThat(list("?size=100").<List<String>>get("$.content[*].id")).isEqualTo(all);
        assertThat(list("?sort=createdAt,asc").<String>get("$.content[0].createdAt")).isEqualTo(start.toString());
    }

    @Test
    void filtersByReadStatusTypeAndTime() {
        notify(NotificationType.PAYMENT_RECEIVED);
        clock.advance(Duration.ofMinutes(1));
        notify(NotificationType.PAYMENT_RECEIVED);
        notify(NotificationType.REFUND_ISSUED);
        api.markAsRead(list("?type=REFUND_ISSUED").<List<String>>get("$.content[*].id").getFirst()).assertOk();

        assertThat(count("?read=true")).isEqualTo(1);
        assertThat(count("?read=false")).isEqualTo(2);
        assertThat(count("?type=PAYMENT_RECEIVED")).isEqualTo(2);
        assertThat(count("?read=true&type=PAYMENT_RECEIVED")).isZero();
        assertThat(count("?from=" + start.plusSeconds(60))).isEqualTo(2);
        assertThat(count("?to=" + start.plusSeconds(60))).isEqualTo(1);
        assertThat(count("?from=" + start + "&to=" + start.plusSeconds(61))).isEqualTo(3);
    }

    @Test
    void listsAllAccountsOrOne() {
        notify(NotificationType.PAYMENT_RECEIVED);
        UUID other = UUID.randomUUID();
        create(other, NotificationType.PAYMENT_COMPLETED);

        Response everyone = api.read(PATH + "?from=" + start).assertOk();
        assertThat(everyone.<List<String>>get("$.content[*].accountId"))
                .containsExactlyInAnyOrder(account.toString(), other.toString());
        assertThat(api.read(PATH + "?accountId=" + other).assertOk().<List<String>>get("$.content[*].accountId"))
                .containsExactly(other.toString());
        assertThat(list("").<List<String>>get("$.content[*].accountId")).containsExactly(account.toString());
        assertThat(api.read(PATH + "/accounts/" + UUID.randomUUID()).assertOk().<Integer>get("$.totalElements"))
                .isZero();
    }

    @Test
    void summarizes() {
        notify(NotificationType.PAYMENT_RECEIVED);
        notify(NotificationType.PAYMENT_RECEIVED);
        notify(NotificationType.PAYMENT_REJECTED);
        api.markAsRead(list("?type=PAYMENT_REJECTED").<List<String>>get("$.content[*].id").getFirst()).assertOk();
        create(UUID.randomUUID(), NotificationType.PAYMENT_COMPLETED);

        Response summary = api.read(PATH + "/summary?accountId=" + account).assertOk();
        assertThat(summary.<Integer>get("$.total")).isEqualTo(3);
        assertThat(summary.<Integer>get("$.unread")).isEqualTo(2);
        assertThat(summary.<Integer>get("$.read")).isEqualTo(1);
        assertThat(summary.<Map<String, Integer>>get("$.byType")).hasSize(NotificationType.values().length)
                .containsEntry("PAYMENT_RECEIVED", 2).containsEntry("PAYMENT_REJECTED", 1)
                .containsEntry("PAYMENT_COMPLETED", 0);
        assertThat(api.read(PATH + "/summary?from=" + start).assertOk().<Integer>get("$.total")).isEqualTo(4);
        assertThat(api.read(PATH + "/summary?to=" + start.minusSeconds(1) + "&accountId=" + account).assertOk()
                .<Integer>get("$.total")).isZero();
    }

    @ParameterizedTest
    @CsvSource({
            "?size=0, size",
            "?size=101, size",
            "?page=-1, page",
            "?sort=message, sort",
            "?type=UNKNOWN, type",
            "?read=perhaps, read",
            "?from=yesterday, from",
            "?from=2026-01-02T00:00:00Z&to=2026-01-01T00:00:00Z, to",
            "?accountId=1, accountId",
            "/summary?accountId=1, accountId",
            "/accounts/1, accountId",
            "/1, id"
    })
    void explainsInvalidRequests(String request, String field) {
        Response problem = api.read(PATH + request).assertProblem(400, "INVALID_NOTIFICATION_REQUEST");

        assertThat(problem.<List<String>>get("$.errors[*].field")).containsExactly(field);
        assertThat(problem.body()).doesNotContain("java", "Exception");
    }

    private void notify(NotificationType type) {
        create(account, type);
    }

    private void create(UUID recipient, NotificationType type) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> service.create(new NewNotification(
                UUID.randomUUID(), recipient, type, UUID.randomUUID(), null, "PAY-TEST00000001",
                new BigDecimal("10.00"), "USD", clock.instant(), "test")));
    }

    private Response list(String query) {
        return api.read(PATH + "/accounts/" + account + query).assertOk();
    }

    private int count(String query) {
        return list(query).get("$.totalElements");
    }
}
