package com.payengine.fraud.ruleset;

import java.util.List;
import java.util.UUID;

import com.payengine.fraud.support.Concurrently;
import com.payengine.fraud.support.FraudDatabase;
import com.payengine.fraud.support.FraudTestClient;
import com.payengine.fraud.support.FraudTestClient.Response;
import com.payengine.fraud.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import org.springframework.beans.factory.annotation.Autowired;

import static com.payengine.fraud.support.FraudTestClient.body;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

@IntegrationTest
class FraudRuleIT {

    private static final String HIGH_AMOUNT = "HIGH_TRANSACTION_AMOUNT";

    @Autowired
    private FraudTestClient fraud;

    @Autowired
    private FraudDatabase database;

    private final UUID source = UUID.randomUUID();

    @AfterEach
    void restoreRules() {
        fraud.restoreRules();
    }

    @Test
    void listsTheDemonstrationRules() {
        Response rules = fraud.read("/api/v1/fraud/rules").assertOk();

        assertThat(rules.<List<String>>get("$[*].ruleCode")).containsExactly("EXCESSIVE_PAYMENT_VELOCITY",
                "HARD_TRANSACTION_LIMIT", "HIGH_ROLLING_VOLUME", HIGH_AMOUNT, "MULTIPLE_BENEFICIARIES",
                "REPEATED_PAYMENT_FAILURES");
        assertThat(rules.<List<Integer>>get("$[*].riskPoints")).containsExactly(50, 100, 50, 50, 40, 40);
        assertThat(rules.<List<Boolean>>get("$[*].hardBlock"))
                .containsExactly(false, true, false, false, false, false);
        assertThat(fraud.rule(HIGH_AMOUNT).<Double>get("$.configuration.minimumAmount")).isEqualTo(5000.0);
        assertThat(database.asOwner().queryForList("SELECT DISTINCT change_reason FROM fraud_rule_versions "
                + "WHERE version_number = 1", String.class)).containsExactly("Demonstration default");
    }

    @Test
    void aChangeAppliesToTheNextAssessmentAndNeverToEarlierOnes() {
        UUID payment = UUID.randomUUID();
        UUID destination = UUID.randomUUID();
        Response before = fraud.assess(body(payment, source, destination, "3000.00")).assertDecision(0, "ALLOW");
        String details = fraud.read("/api/v1/fraud/payments/" + payment + "/assessment").body();
        int version = fraud.rule(HIGH_AMOUNT).get("$.currentVersion");

        Response changed = fraud.update(HIGH_AMOUNT, "\"configuration\": {\"minimumAmount\": 3000.00}").assertOk();

        assertThat(changed.<Integer>get("$.currentVersion")).isEqualTo(version + 1);
        Response after = fraud.assess(source, "3000.00").assertDecision(50, "REVIEW", HIGH_AMOUNT);
        assertThat(after.<Integer>get("$.triggeredRules[0].ruleVersion")).isEqualTo(version + 1);
        // The same payment again, and its stored record.
        assertThat(fraud.assess(body(payment, source, destination, "3000.00")).body()).isEqualTo(before.body());
        assertThat(fraud.read("/api/v1/fraud/payments/" + payment + "/assessment").body()).isEqualTo(details);
    }

    @Test
    void keepsEveryVersionWithItsReason() {
        Response before = fraud.rule(HIGH_AMOUNT);
        int version = before.get("$.currentVersion");

        fraud.update(HIGH_AMOUNT, "\"riskPoints\": 80").assertOk();

        Response rule = fraud.rule(HIGH_AMOUNT);
        assertThat(rule.<Integer>get("$.versions[0].version")).isEqualTo(version + 1);
        assertThat(rule.<Integer>get("$.versions[0].riskPoints")).isEqualTo(80);
        assertThat(rule.<String>get("$.versions[0].changeReason")).isEqualTo("Test");
        assertThat(rule.<Integer>get("$.versions[0].rulesetVersion"))
                .isGreaterThan(rule.get("$.versions[1].rulesetVersion"));
        assertThat(rule.<Object>get("$.versions[1]")).isEqualTo(before.get("$.versions[0]"));
        assertThat(rule.<Object>get("$.configuration")).isEqualTo(before.get("$.configuration"));
        fraud.assess(source, "5000.00").assertDecision(80, "BLOCK", HIGH_AMOUNT);
    }

    @Test
    void aDisabledRuleIsNotEvaluated() {
        fraud.update(HIGH_AMOUNT, "\"enabled\": false").assertOk();

        Response assessment = fraud.assess(source, "6000.00").assertDecision(0, "ALLOW");

        assertThat(fraud.read("/api/v1/fraud/assessments/" + assessment.get("$.assessmentId"))
                .<List<String>>get("$.results[*].ruleCode")).hasSize(5).doesNotContain(HIGH_AMOUNT);
        assertThat(fraud.rule(HIGH_AMOUNT).<Boolean>get("$.enabled")).isFalse();
    }

    @Test
    void allowsEverythingIfAllRulesAreDisabled() {
        List<String> codes = fraud.read("/api/v1/fraud/rules").get("$[*].ruleCode");
        codes.forEach(code -> fraud.update(code, "\"enabled\": false").assertOk());

        fraud.assess(source, "50000.00").assertDecision(0, "ALLOW");
    }

    @Test
    void theHardLimitBlocksWhateverItIsWorth() {
        fraud.update(HIGH_AMOUNT, "\"enabled\": false").assertOk();

        fraud.assess(source, "10000.00").assertDecision(100, "BLOCK", "HARD_TRANSACTION_LIMIT");
        fraud.update("HARD_TRANSACTION_LIMIT", "\"riskPoints\": 10")
                .assertProblem(400, "INVALID_RULE_CONFIGURATION");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "\"configuration\": {\"minimumAmount\": -1}                    | INVALID_RULE_CONFIGURATION",
            "\"configuration\": {\"maximumAttempts\": 1}                   | INVALID_RULE_CONFIGURATION",
            "\"configuration\": {\"minimumAmount\": \"amount > 1\"}        | INVALID_RULE_CONFIGURATION",
            "\"configuration\": \"text\"                                   | INVALID_RULE_CONFIGURATION",
            "\"riskPoints\": 101                                           | INVALID_FRAUD_REQUEST",
            "\"riskPoints\": -1                                            | INVALID_FRAUD_REQUEST",
            "\"hardBlock\": true                                           | INVALID_FRAUD_REQUEST",
            "\"configuration\": null                                       | INVALID_FRAUD_REQUEST"
    })
    void refusesInvalidChangesWithoutRecordingAVersion(String change, String code) {
        String before = fraud.rule(HIGH_AMOUNT).body();
        int ruleset = rulesetVersion();

        fraud.update(HIGH_AMOUNT, change).assertProblem(400, code);

        assertThat(fraud.rule(HIGH_AMOUNT).body()).isEqualTo(before);
        assertThat(rulesetVersion()).isEqualTo(ruleset);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "{\"expectedVersion\": 1, \"riskPoints\": 10}                        | changeReason",
            "{\"expectedVersion\": 1, \"changeReason\": \" \", \"riskPoints\": 1} | changeReason",
            "{\"changeReason\": \"Test\", \"riskPoints\": 10}                    | expectedVersion",
            "{\"expectedVersion\": 1, \"changeReason\": \"Test\"}                | change"
    })
    void requiresAReasonTheKnownVersionAndAChange(String request, String field) {
        String id = fraud.rule(HIGH_AMOUNT).get("$.id");

        Response response = fraud.send(patch("/api/v1/fraud/rules/{id}", id), request)
                .assertProblem(400, "INVALID_FRAUD_REQUEST");

        assertThat(response.<List<String>>get("$.errors[*].field")).containsExactly(field);
    }

    @Test
    void refusesAChangeBasedOnAnOldVersion() {
        Response rule = fraud.rule(HIGH_AMOUNT);
        int version = rule.get("$.currentVersion");
        fraud.update(rule.get("$.id"), version, "\"riskPoints\": 20").assertOk();

        fraud.update(rule.get("$.id"), version, "\"riskPoints\": 30").assertProblem(409, "RULE_VERSION_CONFLICT");

        assertThat(fraud.rule(HIGH_AMOUNT).<Integer>get("$.riskPoints")).isEqualTo(20);
    }

    @Test
    void onlyOneOfSeveralConcurrentChangesWins() throws Exception {
        Response rule = fraud.rule(HIGH_AMOUNT);
        int version = rule.get("$.currentVersion");

        List<Response> responses = Concurrently.run(8,
                i -> fraud.update(rule.get("$.id"), version, "\"riskPoints\": " + (i + 10)));

        assertThat(responses).filteredOn(response -> response.status() == 200).hasSize(1);
        assertThat(responses).filteredOn(response -> response.status() == 409).hasSize(7);
        assertThat(fraud.rule(HIGH_AMOUNT).<Integer>get("$.currentVersion")).isEqualTo(version + 1);
    }

    /** The number of the set and the versions of its rules must describe the same moment. */
    @Test
    void anAssessmentUsesOneConsistentSetOfRulesWhileTheyChange() throws Exception {
        List<Integer> versions = Concurrently.run(9, i -> {
            if (i == 0) {
                for (int change = 0; change < 10; change++) {
                    fraud.update(HIGH_AMOUNT, "\"riskPoints\": " + (change + 1)).assertOk();
                }
                return 0;
            }
            for (int request = 0; request < 10; request++) {
                fraud.assess(UUID.randomUUID(), "5000.00").assertOk();
            }
            return 1;
        });

        assertThat(versions).hasSize(9);
        // Each stored rule version is the newest one that existed in the stored rule set.
        assertThat(database.count("risk_assessment_results result "
                + "JOIN risk_assessments assessment ON assessment.id = result.assessment_id "
                + "JOIN fraud_rules rule ON rule.rule_code = result.rule_code",
                "result.rule_version <> (SELECT max(v.version_number) FROM fraud_rule_versions v "
                        + "WHERE v.rule_id = rule.id AND v.ruleset_version <= assessment.ruleset_version)")).isZero();
    }

    @Test
    void reportsUnknownRules() {
        fraud.read("/api/v1/fraud/rules/" + source).assertProblem(404, "RULE_NOT_FOUND");
        int ruleset = rulesetVersion();
        fraud.update(source.toString(), 1, "\"riskPoints\": 10").assertProblem(404, "RULE_NOT_FOUND");
        assertThat(rulesetVersion()).isEqualTo(ruleset);
    }

    private int rulesetVersion() {
        return database.asOwner().queryForObject("SELECT version FROM fraud_ruleset", Integer.class);
    }
}
