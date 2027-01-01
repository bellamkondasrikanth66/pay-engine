#!/usr/bin/env python3
"""Proves from the databases of the isolated environment that a load test has not damaged any money.

Waits for recovery, events and verification to finish, because a check before that would be incomplete.
Every statement reads; nothing is corrected. Usage: finances.py [folder for the result]

With "--without-verification" it does not wait for the reconciliation, which begins two minutes after a payment.

FINANCES_SQL names another command that runs a query, given as "<command> <database> <query>". The tests of the
containers use it, see docs/deployment/testing.md.
"""
import json
import os
import shlex
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
LIMIT = 300
SQL = shlex.split(os.environ.get("FINANCES_SQL", "")) or [str(HERE / "environment.sh"), "sql"]


def query(database, sql):
    done = subprocess.run([*SQL, database, sql], stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE, universal_newlines=True)
    if done.returncode:
        sys.exit("The query failed: " + done.stderr.strip()[:400])
    return [line.split(" ") for line in done.stdout.splitlines() if line]


def number(database, sql):
    return int(query(database, sql)[0][0])


OPEN_WORK = {
    "payments and refunds": ("payment_db", """
        SELECT (SELECT count(*) FROM payments WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)
             + (SELECT count(*) FROM refunds WHERE COALESCE(lease_expires_at, next_retry_at) IS NOT NULL)"""),
    "payment events": ("payment_db", "SELECT count(*) FROM outbox_events WHERE status <> 'PUBLISHED'"),
    "ledger events": ("ledger_db", "SELECT count(*) FROM outbox_events WHERE status <> 'PUBLISHED'"),
    "simulations": ("account_db", "SELECT count(*) FROM simulation_runs WHERE next_attempt_at IS NOT NULL"),
    "records to verify": ("reconciliation_db", "SELECT count(*) FROM verification_queue"),
}


if "--without-verification" in sys.argv:
    sys.argv.remove("--without-verification")
    del OPEN_WORK["records to verify"]


def wait_for_open_work():
    started = time.time()
    while True:
        waiting = {name: number(*where) for name, where in OPEN_WORK.items()}
        if not any(waiting.values()) or time.time() - started > LIMIT:
            return waiting, round(time.time() - started)
        time.sleep(5)


# Each query counts violations, so the only good result is zero.
LEDGER = {
    "transactions whose debits and credits differ": """
        SELECT count(*) FROM (SELECT t.id FROM journal_transactions t
            LEFT JOIN ledger_entries e ON e.journal_transaction_id = t.id AND e.workspace_id = t.workspace_id
            GROUP BY t.id, t.amount
            HAVING COALESCE(sum(e.amount) FILTER (WHERE e.entry_type = 'DEBIT'), 0) <> t.amount
                OR COALESCE(sum(e.amount) FILTER (WHERE e.entry_type = 'CREDIT'), 0) <> t.amount) x""",
    "negative balances": "SELECT count(*) FROM account_balances WHERE balance < 0",
    "balances that differ from their entries": """
        SELECT count(*) FROM ledger_accounts a JOIN account_balances b ON b.ledger_account_id = a.id
        WHERE b.balance <> COALESCE((SELECT sum(CASE WHEN e.entry_type = a.normal_balance THEN e.amount
            ELSE -e.amount END) FROM ledger_entries e WHERE e.ledger_account_id = a.id), 0)""",
    "workspaces whose funding differs from their wallets": """
        SELECT count(*) FROM (SELECT a.workspace_id FROM ledger_accounts a
            JOIN account_balances b ON b.ledger_account_id = a.id GROUP BY a.workspace_id
            HAVING COALESCE(sum(b.balance) FILTER (WHERE a.account_type = 'SYSTEM_FUNDING'), 0)
                <> COALESCE(sum(b.balance) FILTER (WHERE a.account_type = 'CUSTOMER_WALLET'), 0)) x""",
    "transactions reversed more than once": """
        SELECT count(*) FROM (SELECT reversal_of FROM journal_transactions WHERE reversal_of IS NOT NULL
            GROUP BY reversal_of HAVING count(*) > 1) x""",
    "entries in another workspace than their transaction or account": """
        SELECT count(*) FROM ledger_entries e JOIN journal_transactions t ON t.id = e.journal_transaction_id
        JOIN ledger_accounts a ON a.id = e.ledger_account_id
        WHERE e.workspace_id <> t.workspace_id OR e.workspace_id <> a.workspace_id""",
}

PAID = ("COMPLETED", "REFUND_PENDING", "REFUNDED")


def compare_services():
    """Both databases are read completely and compared here, because neither can see the other."""
    # A workspace that has ended is removed by each service at its own time.
    removed = {row[0] for database in ("ledger_db", "payment_db")
               for row in query(database, "SELECT id FROM purged_workspaces")}
    transfers = {row[0]: row[1:] for row in query("ledger_db", """
        SELECT t.external_reference_id, t.id, t.workspace_id, t.amount, d.external_account_id, c.external_account_id
        FROM journal_transactions t
        JOIN ledger_entries de ON de.journal_transaction_id = t.id AND de.entry_type = 'DEBIT'
        JOIN ledger_entries ce ON ce.journal_transaction_id = t.id AND ce.entry_type = 'CREDIT'
        JOIN ledger_accounts d ON d.id = de.ledger_account_id
        JOIN ledger_accounts c ON c.id = ce.ledger_account_id
        WHERE t.transaction_type = 'TRANSFER'""") if row[2] not in removed}
    reversals = {row[0]: row[1:] for row in query("ledger_db", """
        SELECT external_reference_id, id, workspace_id, amount, reversal_of FROM journal_transactions
        WHERE transaction_type = 'REVERSAL'""") if row[2] not in removed}
    payments = [row for row in query("payment_db", """
        SELECT ledger_reference_id, COALESCE(ledger_transaction_id::text, '-'), workspace_id, amount,
            source_account_id, destination_account_id, status FROM payments""") if row[2] not in removed]
    refunds = [row for row in query("payment_db", """
        SELECT ledger_reference_id, COALESCE(ledger_reversal_id::text, '-'), workspace_id, amount,
            original_ledger_transaction_id, status FROM refunds""") if row[2] not in removed]
    wrong = {
        "completed payments without an identical transfer": sum(
            transfers.get(p[0]) != p[1:6] for p in payments if p[6] in PAID),
        "transfers of payments that are not completed": sum(
            p[0] in transfers for p in payments if p[6] not in PAID),
        "transfers without a payment": len(set(transfers) - {p[0] for p in payments}),
        "completed refunds without an identical reversal": sum(
            reversals.get(r[0]) != r[1:5] for r in refunds if r[5] == "COMPLETED"),
        "reversals without a completed refund": len(
            set(reversals) - {r[0] for r in refunds if r[5] == "COMPLETED"}),
    }
    seen = {}
    for payment in payments:
        seen[payment[6]] = seen.get(payment[6], 0) + 1
    return wrong, {"payments": seen, "transfers": len(transfers), "refunds": len(refunds), "reversals": len(reversals)}


def main():
    waiting, seconds = wait_for_open_work()
    wrong = {name: number("ledger_db", sql) for name, sql in LEDGER.items()}
    between, records = compare_services()
    wrong.update(between)
    wrong["payments that do not belong to exactly one request key"] = number("payment_db", """
        SELECT count(*) FROM payments p WHERE (SELECT count(*) FROM payment_idempotency i
            WHERE i.payment_id = p.id AND i.workspace_id = p.workspace_id AND i.refund_id IS NULL) <> 1""")
    debits, credits = query("ledger_db", """
        SELECT COALESCE(sum(amount) FILTER (WHERE entry_type = 'DEBIT'), 0),
            COALESCE(sum(amount) FILTER (WHERE entry_type = 'CREDIT'), 0) FROM ledger_entries""")[0]
    findings = {row[0]: int(row[1]) for row in query("reconciliation_db", """
        SELECT category, count(*) FROM reconciliation_findings WHERE status <> 'RESOLVED' GROUP BY category""")}
    runs = {" ".join(row[:-1]): int(row[-1]) for row in query("reconciliation_db", """
        SELECT run_type, status, COALESCE(result, 'WITHOUT_RESULT'), count(*) FROM reconciliation_runs
        GROUP BY 1, 2, 3 ORDER BY 1, 2, 3""")}
    complete = not any(waiting.values())
    correct = not any(wrong.values()) and debits == credits
    result = {"correct": correct, "complete": complete, "waited_seconds": seconds, "open_work": waiting,
              "debits": debits, "credits": credits, "violations": wrong, "records": records,
              "open_findings": findings, "reconciliation_runs": runs}
    if len(sys.argv) > 1:
        (Path(sys.argv[1]) / "finances.json").write_text(json.dumps(result, indent=2) + "\n")
    print("Debits %s, credits %s; %s" % (debits, credits, json.dumps(records)))
    for name, count in wrong.items():
        print("  %5d  %s" % (count, name))
    print("Open work after %d s: %s" % (seconds, waiting if not complete else "none"))
    print("Reconciliation: open findings %s, runs %s" % (findings or "none", runs or "none"))
    print("RESULT: %s%s" % ("correct" if correct else "VIOLATED",
                            "" if complete else ", but INCOMPLETE because work is still open"))
    sys.exit(0 if correct and complete and not findings else 1)


if __name__ == "__main__":
    main()
