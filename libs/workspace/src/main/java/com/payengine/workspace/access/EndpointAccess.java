package com.payengine.workspace.access;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpMethod;

/**
 * Which services may call which endpoints. Each service declares one bean of this type. Whatever
 * is not on the list can only be called for local development, or not at all.
 */
public final class EndpointAccess {

    private final List<Rule> rules = new ArrayList<>();

    public EndpointAccess allow(HttpMethod method, String pattern, CallingService... callers) {
        rules.add(new Rule(method, pattern, EnumSet.copyOf(Arrays.asList(callers))));
        return this;
    }

    List<Rule> rules() {
        return List.copyOf(rules);
    }

    record Rule(HttpMethod method, String pattern, Set<CallingService> callers) {

        String[] authorities() {
            return callers.stream().map(CallingService::authority).toArray(String[]::new);
        }
    }
}
