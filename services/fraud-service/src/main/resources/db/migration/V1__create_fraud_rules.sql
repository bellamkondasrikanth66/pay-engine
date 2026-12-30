-- Counts every change to any rule. Its single row is also the lock that makes changes take
-- turns, and an assessment stores its value to name the exact set of rules it used.
CREATE TABLE fraud_ruleset (
    id         SMALLINT    NOT NULL,
    version    INTEGER     NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,

    CONSTRAINT pk_fraud_ruleset PRIMARY KEY (id),
    CONSTRAINT ck_fraud_ruleset_single_row CHECK (id = 1),
    CONSTRAINT ck_fraud_ruleset_version CHECK (version > 0)
);

CREATE TABLE fraud_rules (
    id              UUID         NOT NULL,
    rule_code       VARCHAR(50)  NOT NULL,
    name            VARCHAR(100) NOT NULL,
    description     VARCHAR(500) NOT NULL,
    enabled         BOOLEAN      NOT NULL,
    current_version INTEGER      NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    version         BIGINT       NOT NULL,

    CONSTRAINT pk_fraud_rules PRIMARY KEY (id),
    CONSTRAINT uq_fraud_rules_rule_code UNIQUE (rule_code)
);

-- What a rule looked like at a certain time. Rows are only ever added.
CREATE TABLE fraud_rule_versions (
    id              UUID         NOT NULL,
    rule_id         UUID         NOT NULL,
    version_number  INTEGER      NOT NULL,
    -- The version of the whole set that this change produced.
    ruleset_version INTEGER      NOT NULL,
    configuration   JSONB        NOT NULL,
    risk_points     INTEGER      NOT NULL,
    hard_block      BOOLEAN      NOT NULL,
    enabled         BOOLEAN      NOT NULL,
    change_reason   VARCHAR(255) NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,

    CONSTRAINT pk_fraud_rule_versions PRIMARY KEY (id),
    CONSTRAINT uq_fraud_rule_versions_number UNIQUE (rule_id, version_number),
    CONSTRAINT uq_fraud_rule_versions_enabled UNIQUE (rule_id, version_number, enabled),
    CONSTRAINT fk_fraud_rule_versions_rule FOREIGN KEY (rule_id) REFERENCES fraud_rules (id),
    CONSTRAINT ck_fraud_rule_versions_number CHECK (version_number > 0),
    CONSTRAINT ck_fraud_rule_versions_ruleset CHECK (ruleset_version > 0),
    CONSTRAINT ck_fraud_rule_versions_configuration CHECK (jsonb_typeof(configuration) = 'object'),
    CONSTRAINT ck_fraud_rule_versions_points CHECK (risk_points BETWEEN 0 AND 100),
    -- A hard block always leads to the highest score.
    CONSTRAINT ck_fraud_rule_versions_hard_block CHECK (NOT hard_block OR risk_points = 100),
    CONSTRAINT ck_fraud_rule_versions_reason CHECK (length(trim(change_reason)) > 0)
);

-- A rule always points to one of its own versions and cannot disagree with it. Checked at
-- commit, because a new rule and its first version refer to each other.
ALTER TABLE fraud_rules ADD CONSTRAINT fk_fraud_rules_current_version
    FOREIGN KEY (id, current_version, enabled)
    REFERENCES fraud_rule_versions (rule_id, version_number, enabled)
    DEFERRABLE INITIALLY DEFERRED;

CREATE FUNCTION reject_modification() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed because these records are immutable', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER tr_fraud_rule_versions_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE ON fraud_rule_versions
    FOR EACH STATEMENT EXECUTE FUNCTION reject_modification();

-- The demonstration rules. This runs once per database, so it never resets a changed rule.
INSERT INTO fraud_ruleset (id, version, updated_at) VALUES (1, 1, now());

WITH defaults (rule_code, name, description, configuration, risk_points, hard_block) AS (
    VALUES
        ('HIGH_TRANSACTION_AMOUNT', 'High transaction amount',
         'The payment itself is unusually large.',
         '{"minimumAmount": 5000.00}', 50, FALSE),
        ('HARD_TRANSACTION_LIMIT', 'Hard transaction limit',
         'The payment reaches the limit above which every payment is blocked.',
         '{"minimumAmount": 10000.00}', 100, TRUE),
        ('EXCESSIVE_PAYMENT_VELOCITY', 'Excessive payment velocity',
         'The account attempts many payments within a short time.',
         '{"maximumAttempts": 5, "windowSeconds": 60}', 50, FALSE),
        ('HIGH_ROLLING_VOLUME', 'High rolling volume',
         'The account attempts to send a large total amount within a day.',
         '{"maximumVolume": 15000.00, "windowSeconds": 86400}', 50, FALSE),
        ('MULTIPLE_BENEFICIARIES', 'Multiple beneficiaries',
         'The account pays many different recipients within a short time.',
         '{"maximumBeneficiaries": 5, "windowSeconds": 600}', 40, FALSE),
        ('REPEATED_PAYMENT_FAILURES', 'Repeated payment failures',
         'Several recent payments of the account were refused for a financial reason.',
         '{"minimumFailures": 3, "windowSeconds": 600}', 40, FALSE)
), rules AS (
    INSERT INTO fraud_rules (id, rule_code, name, description, enabled, current_version, created_at, updated_at,
        version)
    SELECT gen_random_uuid(), rule_code, name, description, TRUE, 1, now(), now(), 0 FROM defaults
    RETURNING id, rule_code
)
INSERT INTO fraud_rule_versions (id, rule_id, version_number, ruleset_version, configuration, risk_points, hard_block,
    enabled, change_reason, created_at)
SELECT gen_random_uuid(), rules.id, 1, 1, defaults.configuration::jsonb, defaults.risk_points, defaults.hard_block,
       TRUE, 'Demonstration default', now()
FROM defaults JOIN rules USING (rule_code);

-- The service's login may add a version and make it the current one. It may not add, rename
-- or delete rules, because each rule needs an implementation.
GRANT USAGE ON SCHEMA public TO "${runtimeRole}";
GRANT SELECT ON fraud_ruleset, fraud_rules, fraud_rule_versions TO "${runtimeRole}";
GRANT UPDATE (version, updated_at) ON fraud_ruleset TO "${runtimeRole}";
GRANT UPDATE (enabled, current_version, updated_at, version) ON fraud_rules TO "${runtimeRole}";
GRANT INSERT ON fraud_rule_versions TO "${runtimeRole}";
