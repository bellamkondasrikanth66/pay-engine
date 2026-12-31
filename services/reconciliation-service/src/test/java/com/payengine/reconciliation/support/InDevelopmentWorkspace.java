package com.payengine.reconciliation.support;

import com.payengine.workspace.WorkspaceContext;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;

/** Lets a test use the parts of the service directly, without a request that says which workspace is meant. */
class InDevelopmentWorkspace implements BeforeEachCallback, AfterEachCallback {

    private static final Namespace NAMESPACE = Namespace.create(InDevelopmentWorkspace.class);

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getStore(NAMESPACE).put("scope", WorkspaceContext.use(WorkspaceContext.DEVELOPMENT));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        context.getStore(NAMESPACE).remove("scope", WorkspaceContext.Scope.class).close();
    }
}
