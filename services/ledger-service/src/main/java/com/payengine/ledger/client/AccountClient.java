package com.payengine.ledger.client;

import java.util.UUID;

import com.payengine.ledger.exception.ErrorCode;
import com.payengine.ledger.exception.LedgerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Reads accounts from the account service. */
@Component
public class AccountClient {

    private static final Logger log = LoggerFactory.getLogger(AccountClient.class);

    private final RestClient http;

    public AccountClient(RestClient.Builder builder, @Value("${payengine.account-service.url}") String url) {
        this.http = builder.baseUrl(url).build();
    }

    /**
     * Must not run inside a transaction, because a slow response would then hold database
     * locks. Every failure other than a definite "not found" counts as unavailable, so
     * nothing is posted for an account that could not be checked.
     */
    @Transactional(propagation = Propagation.NEVER)
    public ExternalAccount get(UUID accountId) {
        ExternalAccount account;
        try {
            account = http.get().uri("/api/v1/accounts/{id}", accountId).retrieve().body(ExternalAccount.class);
        }
        catch (HttpClientErrorException.NotFound ex) {
            if (isAccountNotFound(ex)) {
                throw new LedgerException(ErrorCode.ACCOUNT_NOT_FOUND, "Account " + accountId + " was not found.");
            }
            throw unavailable(accountId, ex);
        }
        catch (RestClientException ex) {
            throw unavailable(accountId, ex);
        }
        if (account == null || !accountId.equals(account.id())) {
            throw unavailable(accountId, null);
        }
        return account;
    }

    /** A 404 without the expected code means the URL is wrong, not that the account is missing. */
    private static boolean isAccountNotFound(HttpClientErrorException ex) {
        try {
            ProblemDetail problem = ex.getResponseBodyAs(ProblemDetail.class);
            return problem != null && problem.getProperties() != null
                    && "ACCOUNT_NOT_FOUND".equals(problem.getProperties().get("code"));
        }
        catch (RestClientException unreadable) {
            return false;
        }
    }

    private static LedgerException unavailable(UUID accountId, Exception cause) {
        log.atWarn().addKeyValue("accountId", accountId).setCause(cause).log("Account could not be checked");
        return new LedgerException(ErrorCode.ACCOUNT_SERVICE_UNAVAILABLE,
                "The account could not be checked, so nothing was posted. Try again later.", cause);
    }
}
