package com.payengine.gateway.session;

import com.payengine.gateway.GatewayProperties;
import com.payengine.gateway.error.GatewayError;
import com.payengine.gateway.error.GatewayException;
import com.payengine.observability.MetricsToken;
import reactor.core.publisher.Mono;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.csrf.ServerCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.server.firewall.ServerExchangeRejectedHandler;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatcher.MatchResult;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ServerWebExchange;

/**
 * Who may ask for what. Everything needs a session, except for asking for one and for the health of
 * the gateway.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebFluxSecurity
class SecurityConfiguration {

    SecurityConfiguration(GatewayProperties gateway, SessionProperties sessions,
            @Value("${server.address:}") String address) {
        boolean thisComputerOnly = StringUtils.hasText(address) && LocalClients.isLoopback(address);
        if (gateway.localDevelopment() && !thisComputerOnly) {
            throw new IllegalStateException("LOCAL_DEVELOPMENT_ACCESS=true opens the development workspace, so the "
                    + "gateway must listen on this computer only. Remove the setting, or set "
                    + "API_GATEWAY_ADDRESS=127.0.0.1");
        }
        if (!sessions.secureCookie() && !thisComputerOnly) {
            throw new IllegalStateException("SESSION_COOKIE_SECURE=false lets browsers send the session without "
                    + "encryption, so the gateway must listen on this computer only. Remove the setting, or set "
                    + "API_GATEWAY_ADDRESS=127.0.0.1");
        }
    }

    @Bean
    SecurityWebFilterChain visitorAccess(ServerHttpSecurity http, SessionContextRepository contexts,
            SessionCsrfTokens csrfTokens, VisitorSessions sessions, DevelopmentAccess development,
            MetricsToken collector) {
        return http
                .securityContextRepository(contexts)
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokens)
                        .csrfTokenRequestHandler(new ServerCsrfTokenRequestAttributeHandler())
                        .requireCsrfProtectionMatcher(exchange -> needsCsrfToken(exchange, sessions, development))
                        .accessDeniedHandler((exchange, ex) -> Mono.error(new GatewayException(
                                GatewayError.CSRF_TOKEN_INVALID, "The request does not carry the token of its session. "
                                        + "Load the session again."))))
                .authorizeExchange(requests -> requests
                        .pathMatchers(HttpMethod.GET, "/actuator/health/**").permitAll()
                        .pathMatchers(HttpMethod.GET, MetricsToken.ENDPOINT).access((user, context) -> Mono.just(
                                new AuthorizationDecision(development.isOffered(context.getExchange())
                                        || isCollector(context.getExchange(), collector))))
                        .pathMatchers("/actuator/**").access((user, context) -> Mono.just(
                                new AuthorizationDecision(development.isOffered(context.getExchange()))))
                        .pathMatchers(DemoSessionController.PATH, DemoSessionController.PATH + "/**").permitAll()
                        .anyExchange().hasAnyRole(VisitorAuthentication.ROLE, DevelopmentAccess.ROLE))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((exchange, ex) -> Mono.error(new GatewayException(
                                GatewayError.SESSION_REQUIRED, "There is no active session.")))
                        .accessDeniedHandler((exchange, ex) -> Mono.error(new GatewayException(
                                GatewayError.ENDPOINT_NOT_AVAILABLE, "This endpoint is not available."))))
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .requestCache(ServerHttpSecurity.RequestCacheSpec::disable)
                .headers(headers -> headers
                        // The gateway sets it for every response, also for those that never get here.
                        .cache(ServerHttpSecurity.HeaderSpec.CacheSpec::disable)
                        .contentSecurityPolicy(policy -> policy.policyDirectives(
                                "default-src 'none'; frame-ancestors 'none'")))
                .build();
    }

    /** It asks the gateway directly. What came through the public proxy is refused even with the token. */
    private static boolean isCollector(ServerWebExchange exchange, MetricsToken collector) {
        return !LocalClients.isForwarded(exchange.getRequest())
                && collector.isIn(exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
    }

    /** An unusual spelling of a path gets the same kind of answer as every other invalid request. */
    @Bean
    ServerExchangeRejectedHandler rejectedRequests() {
        return (exchange, ex) -> Mono.error(new GatewayException(GatewayError.BAD_REQUEST,
                "The request cannot be processed."));
    }

    /**
     * Only a cookie can be misused by another page. A launch does not need the token, because it
     * works without a session, never changes an existing one, and needs a header of its own.
     */
    private static Mono<MatchResult> needsCsrfToken(ServerWebExchange exchange, VisitorSessions sessions,
            DevelopmentAccess development) {
        HttpMethod method = exchange.getRequest().getMethod();
        boolean reading = method == HttpMethod.GET || method == HttpMethod.HEAD || method == HttpMethod.OPTIONS;
        boolean launch = method == HttpMethod.POST
                && exchange.getRequest().getURI().getRawPath().equals(DemoSessionController.PATH);
        if (reading || launch || development.isRequested(exchange)) {
            return MatchResult.notMatch();
        }
        return sessions.current(exchange).flatMap(session -> MatchResult.match())
                .switchIfEmpty(MatchResult.notMatch());
    }
}
