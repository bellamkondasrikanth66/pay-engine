package com.payengine.account.customer;

import java.util.UUID;

import com.payengine.account.exception.ConstraintViolations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService {

    private static final Logger log = LoggerFactory.getLogger(CustomerService.class);

    private static final String UNIQUE_EMAIL = "uq_customers_email";

    private final CustomerRepository customers;

    public CustomerService(CustomerRepository customers) {
        this.customers = customers;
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
