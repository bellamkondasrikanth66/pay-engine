package com.payengine.workspace.access;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.payengine.observability.MetricsToken;
import com.payengine.operator.LocalRequests;
import com.payengine.operator.OperatorOnly;
import com.payengine.workspace.WorkspaceAutoConfiguration;
import com.payengine.workspace.Workspaces;
import com.payengine.workspace.access.EndpointAccess.Rule;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Lets only known services call this one, each only what it needs. They authenticate with HTTP Basic
 * and a secret of their own, which is safe only in a private network or with TLS.
 */
@AutoConfiguration(after = WorkspaceAutoConfiguration.class, beforeName = {
        "org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration",
        "org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration"})
@ConditionalOnWebApplication(type = Type.SERVLET)
@EnableConfigurationProperties(ServiceAccessProperties.class)
public class ServiceAccessAutoConfiguration {

    private static final String WORKSPACES = "/internal/v1/workspaces/**";

    private final ServiceAccessProperties properties;

    private final List<Rule> rules;

    private final ServiceIdentity self;

    private final ServiceSecrets secrets;

    private final Set<CallingService> callers = EnumSet.of(CallingService.ACCOUNT_SERVICE);

    ServiceAccessAutoConfiguration(ServiceAccessProperties properties, EndpointAccess endpoints,
            @Value("${spring.application.name}") String name, @Value("${server.address:}") String address) {
        this.properties = properties;
        this.rules = endpoints.rules();
        rules.forEach(rule -> callers.addAll(rule.callers()));
        Set<CallingService> needed = EnumSet.copyOf(callers);
        Optional<CallingService> caller = Stream.of(CallingService.values())
                .filter(service -> service.id().equals(name)).findFirst();
        caller.ifPresent(needed::add);
        this.secrets = new ServiceSecrets(properties.secrets(), needed);
        this.self = new ServiceIdentity(name, caller.map(secrets::of).orElse(""));
        if (properties.localDevelopment() && !isLoopback(address)) {
            throw new IllegalStateException("LOCAL_DEVELOPMENT_ACCESS=true lets every request in, so this service "
                    + "must listen on this computer only. Remove the setting, or set SERVICE_ADDRESS=127.0.0.1");
        }
    }

    private static boolean isLoopback(String address) {
        try {
            return StringUtils.hasText(address) && InetAddress.getByName(address).isLoopbackAddress();
        }
        catch (UnknownHostException ex) {
            return false;
        }
    }

    @Bean
    UserDetailsService callingServices() {
        SecretDigest digest = new SecretDigest();
        return new InMemoryUserDetailsManager(callers.stream().<UserDetails>map(service -> User
                .withUsername(service.id()).password(digest.encode(secrets.of(service)))
                .authorities(service.authority()).build()).toList());
    }

    @Bean
    ServiceIdentity serviceIdentity() {
        return self;
    }

    @Bean
    SecretDigest secretDigest() {
        return new SecretDigest();
    }

    /**
     * Operator functions have credentials of their own, which their guard checks. They cannot be
     * reached with the secret of a service.
     */
    @Bean
    @Order(1)
    SecurityFilterChain operatorFunctions(HttpSecurity http, ObjectProvider<RequestMappingHandlerMapping> handlers,
            JsonMapper json) {
        return stateless(http).securityMatcher(new OperatorFunctions(handlers))
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .addFilterAfter(new WorkspaceFilter(properties.localDevelopment(), json), AuthorizationFilter.class)
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain serviceEndpoints(HttpSecurity http, JsonMapper json, MetricsToken collector) {
        AuthenticationEntryPoint unauthenticated = (request, response, ex) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"PayEngine services\"");
            AccessProblem.AUTHENTICATION_REQUIRED.send(request, response, json);
        };
        return stateless(http)
                .httpBasic(basic -> basic.authenticationEntryPoint(unauthenticated))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler((request, response, ex) ->
                                AccessProblem.ACCESS_DENIED.send(request, response, json)))
                .authorizeHttpRequests(requests -> {
                    requests.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll();
                    requests.requestMatchers(HttpMethod.GET, "/actuator/health/**").permitAll();
                    requests.requestMatchers(HttpMethod.GET, MetricsToken.ENDPOINT).access(allow(collector));
                    for (Rule rule : rules) {
                        requests.requestMatchers(rule.method(), rule.pattern()).access(allow(rule.authorities()));
                    }
                    requests.requestMatchers(WORKSPACES).access(allow(CallingService.ACCOUNT_SERVICE.authority()));
                    requests.anyRequest().access(allow());
                })
                .addFilterAfter(new WorkspaceFilter(properties.localDevelopment(), json), AuthorizationFilter.class)
                .build();
    }

    /** Nothing here depends on cookies, so other websites have nothing to abuse. */
    private static HttpSecurity stateless(HttpSecurity http) {
        return http.csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
    }

    /** These callers, and local requests without credentials if that is enabled. */
    private AuthorizationManager<RequestAuthorizationContext> allow(String... authorities) {
        Set<String> allowed = Set.of(authorities);
        return (authentication, context) -> new AuthorizationDecision(
                Callers.find(authentication.get()).isPresent()
                        ? authentication.get().getAuthorities().stream()
                                .anyMatch(authority -> allowed.contains(authority.getAuthority()))
                        : isLocalDevelopment(context.getRequest()));
    }

    /** The collector of the metrics, which can do nothing else, and local requests. */
    private AuthorizationManager<RequestAuthorizationContext> allow(MetricsToken collector) {
        return (authentication, context) -> collector.isIn(context.getRequest().getHeader(HttpHeaders.AUTHORIZATION))
                ? new AuthorizationDecision(true) : allow().authorize(authentication, context);
    }

    private boolean isLocalDevelopment(HttpServletRequest request) {
        return properties.localDevelopment() && LocalRequests.isLocal(request)
                // Another website in the developer's own browser.
                && !"cross-site".equals(request.getHeader("Sec-Fetch-Site"));
    }

    @Bean
    WorkspaceController workspaceController(Workspaces workspaces) {
        return new WorkspaceController(workspaces);
    }

    @Bean
    DemoLimitHandler demoLimitHandler() {
        return new DemoLimitHandler();
    }

    @Bean
    @ConditionalOnBean(JdbcClient.class)
    DemoLimits demoLimits(JdbcClient jdbc) {
        return new DemoLimits(jdbc);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RestClientCustomizer.class)
    static class Client {

        /** For every client that is built from Spring Boot's own builder. */
        @Bean
        RestClientCustomizer serviceCredentials(ServiceIdentity self) {
            return builder -> builder.requestInterceptor(new ServiceCredentials(self));
        }
    }

    /** All mappings with {@link OperatorOnly}, found once when the first request arrives. */
    private static class OperatorFunctions implements RequestMatcher {

        private final ObjectProvider<RequestMappingHandlerMapping> handlers;

        private volatile List<RequestMatcher> matchers;

        OperatorFunctions(ObjectProvider<RequestMappingHandlerMapping> handlers) {
            this.handlers = handlers;
        }

        @Override
        public boolean matches(HttpServletRequest request) {
            if (matchers == null) {
                matchers = handlers.stream()
                        .flatMap(mapping -> mapping.getHandlerMethods().entrySet().stream())
                        .filter(entry -> OperatorOnly.Methods.isOperatorOnly(entry.getValue()))
                        .flatMap(entry -> matchers(entry.getKey())).toList();
            }
            return matchers.stream().anyMatch(matcher -> matcher.matches(request));
        }

        private static Stream<RequestMatcher> matchers(RequestMappingInfo mapping) {
            return mapping.getPatternValues().stream().flatMap(pattern -> mapping.getMethodsCondition().getMethods()
                    .stream().map(method -> PathPatternRequestMatcher.withDefaults()
                            .matcher(method.asHttpMethod(), pattern)));
        }
    }
}
