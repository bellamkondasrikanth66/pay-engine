-- Every finding is in exactly one category. All statistics are counted by it, so that no
-- finding can appear in two of them. The status of a case is a separate matter.
ALTER TABLE reconciliation_findings ADD COLUMN category VARCHAR(30) NOT NULL GENERATED ALWAYS AS (
    CASE
        WHEN status = 'RESOLVED' THEN 'RESOLVED'
        WHEN status = 'ACKNOWLEDGED' THEN 'HISTORICAL_EXCEPTION'
        WHEN finding_type = 'UNKNOWN_OR_INCONCLUSIVE' THEN 'INCONCLUSIVE'
        ELSE 'FINANCIAL_DISCREPANCY'
    END) STORED;

CREATE INDEX ix_reconciliation_findings_category ON reconciliation_findings (category);
