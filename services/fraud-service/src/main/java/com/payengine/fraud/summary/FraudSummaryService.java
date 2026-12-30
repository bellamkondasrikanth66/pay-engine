package com.payengine.fraud.summary;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.scoring.RiskDecision;
import com.payengine.fraud.summary.FraudSummaryResponse.RuleCount;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class FraudSummaryService {

    private static final OffsetDateTime EARLIEST = OffsetDateTime.of(1, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    private static final OffsetDateTime LATEST = OffsetDateTime.of(9999, 12, 31, 0, 0, 0, 0, ZoneOffset.UTC);

    private final JdbcClient jdbc;

    FraudSummaryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Repeatable read makes both queries describe the same moment. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FraudSummaryResponse summarize(FraudSummaryRequest period) {
        OffsetDateTime from = timeOr(period.from(), EARLIEST);
        OffsetDateTime to = timeOr(period.to(), LATEST);
        List<RuleCount> rules = jdbc.sql("""
                SELECT result.rule_code, count(*) AS triggered
                FROM risk_assessment_results result
                JOIN risk_assessments assessment ON assessment.id = result.assessment_id
                WHERE result.triggered
                  AND assessment.assessment_timestamp >= :from AND assessment.assessment_timestamp < :to
                GROUP BY result.rule_code
                ORDER BY triggered DESC, result.rule_code
                """)
                .param("from", from)
                .param("to", to)
                .query((row, number) -> new RuleCount(FraudRuleType.valueOf(row.getString("rule_code")),
                        row.getLong("triggered")))
                .list();
        return jdbc.sql("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE decision = 'ALLOW') AS allowed,
                       count(*) FILTER (WHERE decision = 'BLOCK') AS blocked,
                       count(*) FILTER (WHERE decision = 'REVIEW') AS review,
                       round(avg(risk_score), 2) AS average_score,
                       count(*) FILTER (WHERE risk_level = 'HIGH') AS high_risk,
                       coalesce(sum(amount) FILTER (WHERE decision = 'BLOCK'), 0.00) AS amount_blocked,
                       coalesce(sum(amount) FILTER (WHERE decision = 'REVIEW'), 0.00) AS amount_held
                FROM risk_assessments
                WHERE assessment_timestamp >= :from AND assessment_timestamp < :to
                """)
                .param("from", from)
                .param("to", to)
                .query((row, number) -> new FraudSummaryResponse(
                        row.getLong("total"),
                        row.getLong("allowed"),
                        row.getLong("blocked"),
                        row.getLong("review"),
                        row.getBigDecimal("average_score"),
                        row.getLong("high_risk"),
                        row.getBigDecimal("amount_blocked"),
                        row.getBigDecimal("amount_held"),
                        "USD",
                        rules,
                        distribution(row.getLong("total"), row.getLong("allowed"), row.getLong("review"),
                                row.getLong("blocked"))))
                .single();
    }

    private static Map<RiskDecision, BigDecimal> distribution(long total, long allowed, long review, long blocked) {
        Map<RiskDecision, BigDecimal> distribution = new EnumMap<>(RiskDecision.class);
        distribution.put(RiskDecision.ALLOW, percentage(allowed, total));
        distribution.put(RiskDecision.REVIEW, percentage(review, total));
        distribution.put(RiskDecision.BLOCK, percentage(blocked, total));
        return distribution;
    }

    private static BigDecimal percentage(long part, long total) {
        return total == 0 ? new BigDecimal("0.00")
                : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    private static OffsetDateTime timeOr(Instant time, OffsetDateTime fallback) {
        return time == null ? fallback : time.atOffset(ZoneOffset.UTC);
    }
}
