package com.payengine.reconciliation.support;

import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

import com.payengine.reconciliation.projection.LedgerSnapshot;

/** The XML report of a ledger test, as Maven writes it with the ledger's own log. */
public final class TestReport {

    public static final String COMMIT = "0123456789abcdef0123456789abcdef01234567";

    private TestReport() {
    }

    public static String naming(LedgerSnapshot... posted) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <testsuite xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" version="3.0.2" \
                name="com.payengine.ledger.posting.IdempotencyIT" time="4.465" tests="1" errors="0">
                  <testcase name="replaySurvivesRestart" classname="com.payengine.ledger.posting.IdempotencyIT">
                    <system-out><![CDATA[%s
                ]]></system-out>
                  </testcase>
                </testsuite>
                """.formatted(Arrays.stream(posted).map(TestReport::logLine).collect(Collectors.joining("\n")));
    }

    private static String logLine(LedgerSnapshot posted) {
        return """
                {"@timestamp":"%s","log":{"level":"INFO","logger":"com.payengine.ledger.posting.PostingEngine"},\
                "process":{"pid":4711,"thread":{"name":"main"}},"service":{"name":"ledger-service"},\
                "message":"Transaction posted","correlationId":"%s","transactionId":"%s","referenceId":"%s",\
                "transactionType":"%s","ecs":{"version":"8.11"}}""".formatted(posted.createdAt().plusMillis(3),
                UUID.randomUUID(), posted.id(), posted.referenceId(), posted.type());
    }

    /** Registers a report as the owner of the database does with the script. */
    public static UUID register(ReconciliationDatabase database, String report) {
        return database.asOwner().queryForObject("SELECT register_test_run(?, 'TEST-report.xml', ?, 'test-owner')",
                UUID.class, report, COMMIT);
    }
}
