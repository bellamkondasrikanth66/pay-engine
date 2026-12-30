package com.payengine.payment.client;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Reads accounts from the account service. Must not run while a transaction is open. */
@Component
@Transactional(propagation = Propagation.NEVER)
public class AccountClient {

    private final RestClient http;

    public AccountClient(RestClient accountServiceHttp) {
        this.http = accountServiceHttp;
    }

    /** Anything other than an account or a definite "not found" counts as unavailable. */
    public ServiceResult<ExternalAccount> get(UUID accountId) {
        try {
            ExternalAccount account = http.get().uri("/api/v1/accounts/{id}", accountId)
                    .retrieve().body(ExternalAccount.class);
            if (account != null && accountId.equals(account.id())) {
                return ServiceResult.succeeded(200, account);
            }
            return unavailable(200);
        }
        catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404 && "ACCOUNT_NOT_FOUND".equals(ServiceFailures.codeOf(ex))) {
                return ServiceResult.unsuccessful(CallOutcome.REJECTED, 404, "ACCOUNT_NOT_FOUND",
                        "Account " + accountId + " was not found.");
            }
            return unavailable(ex.getStatusCode().value());
        }
        catch (RestClientException ex) {
            return unavailable(null);
        }
    }

    private static ServiceResult<ExternalAccount> unavailable(Integer httpStatus) {
        return ServiceResult.unsuccessful(CallOutcome.UNAVAILABLE, httpStatus, "ACCOUNT_SERVICE_UNAVAILABLE",
                "The accounts could not be checked.");
    }
}
