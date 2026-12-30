package com.payengine.fraud.alert;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.FraudTestClient.Response;
import com.payengine.fraud.support.IntegrationTest;
import com.payengine.fraud.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.fraud.support.FraudTestClient.body;
import static org.assertj.core.api.Assertions.assertThat;

@IntegrationTest
class FraudAlertIT {

    private static final String ALERTS = "/api/v1/fraud/alerts";

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private MutableClock clock;

    private final UUID source = UUID.randomUUID();

    private final UUID destination = UUID.randomUUID();

    @Test
    void describesAHeldPayment() {
        UUID payment = UUID.randomUUID();
        Response assessment = fraud.assess(body(payment, source, destination, "6000.00")).assertOk();

        Response page = fraud.read(ALERTS + "?paymentId=" + payment).assertOk();

        assertThat(page.<Integer>get("$.totalElements")).isEqualTo(1);
        Response alert = fraud.read(ALERTS + "/" + page.get("$.content[0].id")).assertOk();
        assertThat(alert.asMap()).isEqualTo(page.get("$.content[0]"));
        assertThat(alert.<String>get("$.assessmentId")).isEqualTo(assessment.get("$.assessmentId"));
        assertThat(alert.<String>get("$.paymentId")).isEqualTo(payment.toString());
        assertThat(alert.<String>get("$.accountId")).isEqualTo(source.toString());
        assertThat(alert.<String>get("$.severity")).isEqualTo("MEDIUM");
        assertThat(alert.<String>get("$.status")).isEqualTo("OPEN");
        assertThat(alert.<String>get("$.reason")).contains("HIGH_TRANSACTION_AMOUNT (50)");
        assertThat(alert.<String>get("$.createdAt")).isEqualTo(assessment.get("$.assessedAt"));
    }

    @Test
    void combinesFilters() {
        String start = clock.instant().toString();
        fraud.assess(source, destination, "6000.00").assertDecision(50, "REVIEW", "HIGH_TRANSACTION_AMOUNT");
        clock.advance(Duration.ofSeconds(1));
        String middle = clock.instant().toString();
        fraud.assess(source, destination, "20000.00").assertOk();
        fraud.assess(source, destination, "1.00").assertDecision(50, "REVIEW", "HIGH_ROLLING_VOLUME");

        assertThat(scores("")).containsExactlyInAnyOrder(50, 100, 50);
        assertThat(scores("&riskLevel=HIGH")).containsExactly(100);
        assertThat(scores("&decision=REVIEW")).containsExactly(50, 50);
        assertThat(scores("&decision=ALLOW")).isEmpty();
        assertThat(scores("&decision=REVIEW&riskLevel=HIGH")).isEmpty();
        assertThat(scores("&ruleCode=HARD_TRANSACTION_LIMIT")).containsExactly(100);
        assertThat(scores("&ruleCode=HIGH_ROLLING_VOLUME")).containsExactlyInAnyOrder(100, 50);
        assertThat(scores("&ruleCode=MULTIPLE_BENEFICIARIES")).isEmpty();
        assertThat(scores("&from=" + start + "&to=" + middle)).containsExactly(50);
        assertThat(scores("&from=" + middle)).hasSize(2);
        assertThat(scores("&sort=riskScore,desc")).containsExactly(100, 50, 50);
        assertThat(scores("&sort=riskScore")).containsExactly(50, 50, 100);
    }

    /** All alerts have the same time, so only the ID keeps the pages apart. */
    @Test
    void pagesAreCompleteAndDoNotOverlap() {
        for (int i = 0; i < 7; i++) {
            fraud.assess(source, destination, "6000.00").assertOk();
        }

        List<String> ids = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            Response response = fraud.read(ALERTS + "?accountId=" + source + "&size=3&page=" + page).assertOk();
            assertThat(response.<Integer>get("$.totalElements")).isEqualTo(7);
            assertThat(response.<Integer>get("$.totalPages")).isEqualTo(3);
            ids.addAll(response.get("$.content[*].id"));
        }

        assertThat(ids).hasSize(7).doesNotHaveDuplicates().isSorted();
        Response beyond = fraud.read(ALERTS + "?accountId=" + source + "&page=9").assertOk();
        assertThat(beyond.<List<Object>>get("$.content")).isEmpty();
        assertThat(beyond.<Integer>get("$.size")).isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({"size=0,size", "size=101,size", "page=-1,page", "decision=MAYBE,decision", "riskLevel=1,riskLevel",
            "ruleCode=NONE,ruleCode", "accountId=1,accountId", "from=yesterday,from", "sort=reason,sort",
            "'sort=createdAt;DROP TABLE x',sort", "from=2026-02-01T00:00:00Z&to=2026-01-01T00:00:00Z,to"})
    void refusesInvalidParameters(String query, String field) {
        Response response = fraud.read(ALERTS + "?" + query.replace(" ", "%20"))
                .assertProblem(400, "INVALID_FRAUD_REQUEST");

        assertThat(response.<List<String>>get("$.errors[*].field")).containsExactly(field);
    }

    @Test
    void reportsUnknownAlert() {
        fraud.read(ALERTS + "/" + source).assertProblem(404, "ALERT_NOT_FOUND");
    }

    private List<Integer> scores(String filter) {
        return fraud.read(ALERTS + "?accountId=" + source + filter).assertOk().get("$.content[*].riskScore");
    }
}
