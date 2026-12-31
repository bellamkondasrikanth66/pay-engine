package com.payengine.account.wallet;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.payengine.account.correlation.CorrelationId;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Asks the ledger service for wallets. It is the only thing that this service can ask the ledger for. */
@Component
class LedgerClient {

    private final RestClient http;

    LedgerClient(RestClient.Builder builder, @Value("${payengine.ledger-service.url}") String url,
            @Value("${payengine.ledger-service.connect-timeout}") Duration connectTimeout,
            @Value("${payengine.ledger-service.response-timeout}") Duration responseTimeout) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        requests.setReadTimeout(responseTimeout);
        this.http = builder.baseUrl(url).requestFactory(requests).build();
    }

    /**
     * Opens an empty wallet, or finds the one that exists already, so repeating this is always safe.
     * Must not run inside a transaction, because a slow response would then hold database locks.
     *
     * @throws WalletNotConfirmedException if there may be no wallet, whatever the reason
     */
    @Transactional(propagation = Propagation.NEVER)
    public void openWallet(UUID accountId) {
        Wallet wallet;
        try {
            wallet = http.post().uri("/internal/v1/ledger/accounts")
                    .header(CorrelationId.HEADER, CorrelationId.current())
                    .body(new OpenWallet(accountId))
                    .retrieve().body(Wallet.class);
        }
        catch (RestClientResponseException ex) {
            throw new WalletNotConfirmedException("HTTP_" + ex.getStatusCode().value(), ex);
        }
        catch (RestClientException ex) {
            throw new WalletNotConfirmedException("NO_USABLE_RESPONSE", ex);
        }
        // For example, another program that answers at this address.
        if (wallet == null || !accountId.equals(wallet.accountId())) {
            throw new WalletNotConfirmedException("NO_USABLE_RESPONSE", null);
        }
    }

    private record OpenWallet(UUID accountId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Wallet(UUID accountId) {
    }
}
