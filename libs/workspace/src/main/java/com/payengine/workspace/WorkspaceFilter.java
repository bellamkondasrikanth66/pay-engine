package com.payengine.workspace;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.filter.OncePerRequestFilter;

/** Every request belongs to the development workspace, because there is no other one yet. */
class WorkspaceFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try (WorkspaceContext.Scope scope = WorkspaceContext.use(WorkspaceContext.DEVELOPMENT)) {
            chain.doFilter(request, response);
        }
    }
}
