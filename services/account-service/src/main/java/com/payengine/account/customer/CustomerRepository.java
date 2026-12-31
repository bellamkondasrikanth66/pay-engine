package com.payengine.account.customer;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    @Query("""
            SELECT new com.payengine.account.customer.CustomerName(customer.id, customer.firstName, customer.lastName)
            FROM Customer customer WHERE customer.id IN :ids""")
    List<CustomerName> findNames(Collection<UUID> ids);
}
