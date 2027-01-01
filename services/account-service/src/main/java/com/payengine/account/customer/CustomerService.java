package com.payengine.account.customer;

import java.util.UUID;

import com.payengine.account.exception.ConstraintViolations;
import com.payengine.observability.Committed;
import com.payengine.workspace.access.DemoLimits;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService {

    private static final Logger log = LoggerFactory.getLogger(CustomerService.class);

    private static final String UNIQUE_EMAIL = "uq_customers_email";

    private final CustomerRepository customers;

    private final DemoLimits limits;

    private final int maxCustomers;

    private final Counter created;

    public CustomerService(CustomerRepository customers, DemoLimits limits,
            @Value("${payengine.demo.max-customers}") int maxCustomers, MeterRegistry meters) {
        this.customers = customers;
        this.limits = limits;
        this.maxCustomers = maxCustomers;
        this.created = meters.counter("payengine.customers.created");
    }

    /**
     * Relies on the unique constraint alone to detect duplicates. Checking first would
     * still let two simultaneous requests through.
     */
    @Transactional
    public CustomerResponse create(CreateCustomerRequest request) {
        Customer customer = new Customer(request.firstName(), request.lastName(), request.email());
        try {
            customers.saveAndFlush(customer);
        }
        catch (DataIntegrityViolationException ex) {
            if (ConstraintViolations.isViolationOf(ex, UNIQUE_EMAIL)) {
                throw new DuplicateEmailException(ex);
            }
            throw ex;
        }
        limits.count("CUSTOMER", maxCustomers, "new customers");
        Committed.count(created::increment);
        log.atInfo().addKeyValue("customerId", customer.getId()).log("Customer created");
        return CustomerResponse.from(customer);
    }

    @Transactional(readOnly = true)
    public CustomerResponse get(UUID id) {
        return customers.findById(id)
                .map(CustomerResponse::from)
                .orElseThrow(() -> new CustomerNotFoundException(id));
    }
}
