package com.payengine.payment.payment;

/** The current state of the payment that a request asked for, and whether it already existed. */
record SubmittedPayment(PaymentResponse payment, boolean replayed) {
}
