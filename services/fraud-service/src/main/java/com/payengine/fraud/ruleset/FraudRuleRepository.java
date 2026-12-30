package com.payengine.fraud.ruleset;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.payengine.fraud.rule.ConfiguredRule;
import com.payengine.fraud.rule.FraudRuleType;
import com.payengine.fraud.rule.RuleSet;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class FraudRuleRepository {

    private static final String CURRENT_RULES = """
            SELECT rule.id, rule.rule_code, rule.name, rule.description, rule.enabled, rule.current_version,
                   current.risk_points, current.hard_block, current.configuration, rule.created_at, rule.updated_at
            FROM fraud_rules rule
            JOIN fraud_rule_versions current
              ON current.rule_id = rule.id AND current.version_number = rule.current_version
            """;

    private final JdbcClient jdbc;

    private final RuleConfigurations configurations;

    FraudRuleRepository(JdbcClient jdbc, RuleConfigurations configurations) {
        this.jdbc = jdbc;
        this.configurations = configurations;
    }

    /**
     * Reads everything with one statement. A statement sees one moment of the database, so the
     * result can never mix the rules from before and after a change.
     */
    RuleSet findActive() {
        int[] version = new int[1];
        List<Optional<ConfiguredRule>> rules = jdbc.sql("""
                SELECT ruleset.version AS ruleset_version, rule.rule_code, rule.current_version,
                       current.configuration, current.risk_points, current.hard_block
                FROM fraud_ruleset ruleset
                LEFT JOIN fraud_rules rule ON rule.enabled
                LEFT JOIN fraud_rule_versions current
                  ON current.rule_id = rule.id AND current.version_number = rule.current_version
                """)
                .query((row, number) -> {
                    version[0] = row.getInt("ruleset_version");
                    // One row without a rule remains if every rule is disabled.
                    return Optional.ofNullable(row.getString("rule_code")).map(FraudRuleType::valueOf)
                            .map(type -> configured(type, row));
                })
                .list();
        return new RuleSet(version[0], rules.stream().flatMap(Optional::stream).toList());
    }

    private ConfiguredRule configured(FraudRuleType type, ResultSet row) {
        try {
            return new ConfiguredRule(type, row.getInt("current_version"),
                    configurations.parse(type, row.getString("configuration")), row.getInt("risk_points"),
                    row.getBoolean("hard_block"));
        }
        catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    List<RuleResponse> findAll() {
        return jdbc.sql(CURRENT_RULES + "ORDER BY rule.rule_code").query((row, number) -> rule(row)).list();
    }

    Optional<RuleResponse> find(UUID id) {
        return jdbc.sql(CURRENT_RULES + "WHERE rule.id = :id").param("id", id)
                .query((row, number) -> rule(row)).optional();
    }

    List<RuleVersion> findVersions(RuleResponse rule) {
        return jdbc.sql("""
                SELECT version_number, ruleset_version, enabled, risk_points, hard_block, configuration,
                       change_reason, created_at
                FROM fraud_rule_versions WHERE rule_id = :id ORDER BY version_number DESC
                """)
                .param("id", rule.id())
                .query((row, number) -> new RuleVersion(
                        row.getInt("version_number"),
                        row.getInt("ruleset_version"),
                        row.getBoolean("enabled"),
                        row.getInt("risk_points"),
                        row.getBoolean("hard_block"),
                        configurations.parse(rule.ruleCode(), row.getString("configuration")),
                        row.getString("change_reason"),
                        instant(row, "created_at")))
                .list();
    }

    /** Begins a change. Other changes wait here until the caller's transaction ends. */
    int startNextRuleset(Instant now) {
        return jdbc.sql("UPDATE fraud_ruleset SET version = version + 1, updated_at = :now RETURNING version")
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query(Integer.class)
                .single();
    }

    /** Adds the version first, because the rule may only point to one that exists. */
    void addVersion(UUID ruleId, RuleVersion version) {
        jdbc.sql("""
                INSERT INTO fraud_rule_versions (id, rule_id, version_number, ruleset_version, configuration,
                    risk_points, hard_block, enabled, change_reason, created_at)
                VALUES (gen_random_uuid(), :ruleId, :version, :rulesetVersion, CAST(:configuration AS JSONB),
                    :riskPoints, :hardBlock, :enabled, :changeReason, :now)
                """)
                .param("ruleId", ruleId)
                .param("version", version.version())
                .param("rulesetVersion", version.rulesetVersion())
                .param("configuration", configurations.toJson(version.configuration()))
                .param("riskPoints", version.riskPoints())
                .param("hardBlock", version.hardBlock())
                .param("enabled", version.enabled())
                .param("changeReason", version.changeReason())
                .param("now", version.createdAt().atOffset(ZoneOffset.UTC))
                .update();
        jdbc.sql("""
                UPDATE fraud_rules
                SET current_version = :version, enabled = :enabled, updated_at = :now, version = version + 1
                WHERE id = :ruleId
                """)
                .param("ruleId", ruleId)
                .param("version", version.version())
                .param("enabled", version.enabled())
                .param("now", version.createdAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    private RuleResponse rule(ResultSet row) throws SQLException {
        FraudRuleType type = FraudRuleType.valueOf(row.getString("rule_code"));
        return new RuleResponse(
                row.getObject("id", UUID.class),
                type,
                row.getString("name"),
                row.getString("description"),
                row.getBoolean("enabled"),
                row.getInt("current_version"),
                row.getInt("risk_points"),
                row.getBoolean("hard_block"),
                configurations.parse(type, row.getString("configuration")),
                instant(row, "created_at"),
                instant(row, "updated_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
}
