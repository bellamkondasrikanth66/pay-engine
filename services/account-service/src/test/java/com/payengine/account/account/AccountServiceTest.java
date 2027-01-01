package com.payengine.account.account;

import java.sql.SQLException;
import java.util.UUID;

import com.payengine.account.customer.CustomerRepository;
import com.payengine.account.wallet.WalletRequests;
import com.payengine.workspace.access.DemoLimits;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    private static final CreateAccountRequest REQUEST =
            new CreateAccountRequest(UUID.randomUUID(), AccountType.CHECKING, Currency.USD);

    @Mock
    private AccountRepository accounts;

    @Mock
    private CustomerRepository customers;

    @Mock
    private AccountNumberGenerator accountNumbers;

    @Mock
    private WalletRequests walletRequests;

    @Mock
    private PlatformTransactionManager transactionManager;

    @Mock
    private DemoLimits limits;

    private AccountService service;

    @BeforeEach
    void customerExists() {
        service = new AccountService(accounts, customers, accountNumbers, walletRequests, transactionManager, limits,
                30, new SimpleMeterRegistry());
        given(customers.existsById(REQUEST.customerId())).willReturn(true);
    }

    @Test
    void stopsRetryingWhenEveryAccountNumberIsTaken() {
        given(accounts.saveAndFlush(any())).willThrow(violationOf("uq_accounts_account_number"));

        assertThatThrownBy(() -> service.create(REQUEST)).isInstanceOf(IllegalStateException.class);

        verify(accountNumbers, times(5)).generate();
    }

    @Test
    void doesNotRetryOtherConstraintViolations() {
        DataIntegrityViolationException violation = violationOf("ck_accounts_currency");
        given(accounts.saveAndFlush(any())).willThrow(violation);

        assertThatThrownBy(() -> service.create(REQUEST)).isSameAs(violation);

        verify(accountNumbers, times(1)).generate();
    }

    private static DataIntegrityViolationException violationOf(String constraint) {
        return new DataIntegrityViolationException("violation",
                new ConstraintViolationException("violation", new SQLException(), constraint));
    }
}
