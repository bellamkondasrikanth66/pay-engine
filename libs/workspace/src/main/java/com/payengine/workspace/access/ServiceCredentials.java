package com.payengine.workspace.access;

import java.io.IOException;

import com.payengine.workspace.WorkspaceContext;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/** Tells the called service who is calling, and for which workspace. */
class ServiceCredentials implements ClientHttpRequestInterceptor {

    private final ServiceIdentity self;

    ServiceCredentials(ServiceIdentity self) {
        this.self = self;
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        request.getHeaders().setBasicAuth(self.name(), self.secret());
        WorkspaceContext.find().ifPresent(
                workspace -> request.getHeaders().set(WorkspaceFilter.HEADER, workspace.toString()));
        return execution.execute(request, body);
    }
}
