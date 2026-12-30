package com.payengine.fraud.alert;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.payengine.fraud.exception.ErrorCode;
import com.payengine.fraud.exception.FraudException;
import com.payengine.fraud.scoring.RiskLevel;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The alerts about payments that were held or blocked. */
@Repository
public class FraudAlerts {

    private final JdbcClient jdbc;

    FraudAlerts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Belongs to the transaction that stores the assessment. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void raise(UUID assessmentId, UUID paymentId, UUID accountId, RiskLevel severity, int riskScore,
            String reason, Instant now) {
        jdbc.sql("""
                INSERT INTO fraud_alerts (id, assessment_id, payment_id, account_id, severity, risk_score, status,
                    reason, created_at)
                VALUES (gen_random_uuid(), :assessmentId, :paymentId, :accountId, :severity, :riskScore, 'OPEN',
                    :reason, :now)
                """)
                .param("assessmentId", assessmentId)
                .param("paymentId", paymentId)
                .param("accountId", accountId)
                .param("severity", severity.name())
                .param("riskScore", riskScore)
                .param("reason", reason)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    @Transactional(readOnly = true)
    public FraudAlertResponse get(UUID id) {
        return jdbc.sql("SELECT * FROM fraud_alerts WHERE id = :id").param("id", id)
                .query((row, number) -> alert(row)).optional()
                .orElseThrow(() -> new FraudException(ErrorCode.ALERT_NOT_FOUND, "Alert " + id + " was not found."));
    }

    @Transactional(readOnly = true)
    public FraudAlertPageResponse search(FraudAlertSearchRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        String condition = condition(request, parameters);
        long total = jdbc.sql("SELECT count(*) FROM fraud_alerts alert WHERE " + condition).params(parameters)
                .query(Long.class).single();
        parameters.put("size", request.size());
        parameters.put("offset", (long) request.page() * request.size());
        List<FraudAlertResponse> alerts = jdbc.sql("SELECT * FROM fraud_alerts alert WHERE " + condition
                        + " ORDER BY " + request.orderBy() + " LIMIT :size OFFSET :offset")
                .params(parameters).query((row, number) -> alert(row)).list();
        return FraudAlertPageResponse.of(alerts, request, total);
    }

    /** Built from fixed texts. Every value from the request is a parameter. */
    private static String condition(FraudAlertSearchRequest request, Map<String, Object> parameters) {
        List<String> conditions = new ArrayList<>(List.of("TRUE"));
        add("alert.payment_id = :paymentId", "paymentId", request.paymentId(), conditions, parameters);
        add("alert.account_id = :accountId", "accountId", request.accountId(), conditions, parameters);
        add("alert.severity = :riskLevel", "riskLevel", nameOf(request.riskLevel()), conditions, parameters);
        add("EXISTS (SELECT FROM risk_assessments assessment WHERE assessment.id = alert.assessment_id "
                + "AND assessment.decision = :decision)", "decision", nameOf(request.decision()), conditions,
                parameters);
        add("EXISTS (SELECT FROM risk_assessment_results result WHERE result.assessment_id = alert.assessment_id "
                + "AND result.rule_code = :ruleCode AND result.triggered)", "ruleCode", nameOf(request.ruleCode()),
                conditions, parameters);
        add("alert.created_at >= :from", "from", utc(request.from()), conditions, parameters);
        add("alert.created_at < :to", "to", utc(request.to()), conditions, parameters);
        return String.join(" AND ", conditions);
    }

    private static void add(String condition, String name, Object value, List<String> conditions,
            Map<String, Object> parameters) {
        if (value != null) {
            conditions.add(condition);
            parameters.put(name, value);
        }
    }

    private static String nameOf(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static OffsetDateTime utc(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }

    private static FraudAlertResponse alert(ResultSet row) throws SQLException {
        return new FraudAlertResponse(
                row.getObject("id", UUID.class),
                row.getObject("assessment_id", UUID.class),
                row.getObject("payment_id", UUID.class),
                row.getObject("account_id", UUID.class),
                RiskLevel.valueOf(row.getString("severity")),
                row.getInt("risk_score"),
                FraudAlertStatus.valueOf(row.getString("status")),
                row.getString("reason"),
                row.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
