#!/usr/bin/env python3
"""Uses a running deployment like one visitor: ./scripts/deploy-local.sh smoke

The records belong to a demo workspace, which PayEngine removes an hour later.
"""
import sys

from deployment import DemoIsFull, Visitor, wait_until


def main():
    try:
        visitor = Visitor().launch()
    except DemoIsFull as reason:
        print("No workspace is free, so nothing was tried out: %s" % reason)
        sys.exit(3)
    print("A workspace was ready after %s seconds, with %d accounts" % (visitor.seconds, len(visitor.accounts)))
    before = visitor.balances()
    source, destination = visitor.checking[:2]
    answer = visitor.pay(source, destination, "1.25")
    assert answer.status in (201, 202), answer.body
    payment = answer.json()["id"]
    wait_until(lambda: visitor.status_of(payment) == "COMPLETED", 60, "The payment")
    after = visitor.balances()
    assert before[source] - after[source] == after[destination] - before[destination] > 0, "The balances are wrong"
    assert sum(before.values()) == sum(after.values()), "Money appeared or disappeared"
    print("A payment completed, and both balances are right")
    assert visitor.refund(payment).status in (201, 202)
    wait_until(lambda: visitor.status_of(payment) == "REFUNDED", 60, "The refund")
    assert visitor.balances() == before, "The refund did not restore the balances"
    print("A refund completed, and the balances are as before")
    wait_until(lambda: any(one["paymentId"] == payment for one in visitor.read("/notifications?size=50")["content"]), 60,
               "A notification")
    print("The notification arrived")
    assert visitor.exit() == 204
    assert visitor.get("/accounts").status == 401, "The session still works after leaving"
    print("After leaving, the session opens nothing")


main()
