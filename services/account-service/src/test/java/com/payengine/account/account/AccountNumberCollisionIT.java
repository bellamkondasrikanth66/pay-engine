package com.payengine.account.account;

import com.payengine.account.IntegrationTest;
import com.payengine.account.customer.Customer;
import com.payengine.account.customer.CustomerRepository;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@IntegrationTest
class AccountNumberCollisionIT {

    @Autowired
    private AccountService accountService;

    @Autowired
    private CustomerRepository customers;

    @MockitoBean
    private AccountNumberGenerator accountNumbers;

    @Test
    void retriesWithNewNumberWhenTheFirstIsTaken() {
        given(accountNumbers.generate()).willReturn("PE000000000001", "PE000000000001", "PE000000000002");
        Customer customer = customers.save(new Customer("John", "Smith", "collision@example.com"));
        CreateAccountRequest request =
                new CreateAccountRequest(customer.getId(), AccountType.CHECKING, Currency.USD);

        assertThat(accountService.create(request).accountNumber()).isEqualTo("PE000000000001");
        assertThat(accountService.create(request).accountNumber()).isEqualTo("PE000000000002");
    }
}
