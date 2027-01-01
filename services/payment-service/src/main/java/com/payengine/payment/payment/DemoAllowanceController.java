package com.payengine.payment.payment;

import java.util.UUID;

import com.payengine.workspace.access.DemoLimits;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Lets the Simulation Lab use the visitor's allowance. Its payments happen in a workspace of their
 * own, but count like the visitor's own payments.
 */
@Hidden
@RestController
@RequestMapping("/internal/v1/demo-allowance")
class DemoAllowanceController {

    private final DemoLimits limits;

    private final DemoPaymentLimits demo;

    private final JdbcClient jdbc;

    DemoAllowanceController(DemoLimits limits, DemoPaymentLimits demo, JdbcClient jdbc) {
        this.limits = limits;
        this.demo = demo;
        this.jdbc = jdbc;
    }

    @GetMapping
    @Transactional(readOnly = true)
    Allowance get() {
        return new Allowance(demo.maxPayments(), limits.used(DemoPaymentLimits.ACTIVITY));
    }

    /** Takes all of the payments or none. Repeating it for the same run takes nothing more. */
    @PutMapping("/simulations/{runId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    void reserve(@PathVariable UUID runId, @Valid @RequestBody Reservation reservation) {
        boolean first = jdbc.sql("""
                INSERT INTO simulation_reservations (run_id, payments) VALUES (:run, :payments) ON CONFLICT DO NOTHING
                """).param("run", runId).param("payments", reservation.payments()).update() == 1;
        if (first) {
            limits.take(DemoPaymentLimits.ACTIVITY, reservation.payments(), demo.maxPayments(),
                    DemoPaymentLimits.DESCRIPTION);
        }
    }

    record Allowance(int maxPayments, int usedPayments) {
    }

    record Reservation(@Min(1) @Max(5) int payments) {
    }
}
