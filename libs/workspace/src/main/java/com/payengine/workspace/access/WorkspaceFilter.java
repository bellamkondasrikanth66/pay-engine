package com.payengine.workspace.access;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

import com.payengine.workspace.WorkspaceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Selects the workspace of an authorized request. Only authenticated services can name one. All
 * other requests are local ones and belong to the development workspace, whatever they say.
 */
class WorkspaceFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Workspace-Id";

    private final boolean localDevelopment;

    private final JsonMapper json;

    WorkspaceFilter(boolean localDevelopment, JsonMapper json) {
        this.localDevelopment = localDevelopment;
        this.json = json;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Optional<CallingService> caller = Callers.find(SecurityContextHolder.getContext().getAuthentication());
        if (caller.isPresent() && isAboutWorkspaces(request)) {
            chain.doFilter(request, response);
            return;
        }
        UUID workspace = caller.isPresent() ? parse(request.getHeader(HEADER)) : WorkspaceContext.DEVELOPMENT;
        if (workspace == null) {
            AccessProblem.WORKSPACE_REQUIRED.send(request, response, json);
        }
        // A last check of what the gateway already guarantees: no visitor works in this workspace.
        else if (caller.filter(CallingService.API_GATEWAY::equals).isPresent()
                && workspace.equals(WorkspaceContext.DEVELOPMENT) && !localDevelopment) {
            AccessProblem.WORKSPACE_NOT_ALLOWED.send(request, response, json);
        }
        else {
            try (WorkspaceContext.Scope scope = WorkspaceContext.use(workspace)) {
                chain.doFilter(request, response);
            }
        }
    }

    /** Requests that create or end a workspace name it in their path. They read no other records. */
    private static boolean isAboutWorkspaces(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/internal/v1/workspaces/")
                || request.getRequestURI().startsWith("/internal/v1/demo-workspaces/");
    }

    private static UUID parse(String value) {
        if (value == null || value.length() != 36) {
            return null;
        }
        try {
            return UUID.fromString(value);
        }
        catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
