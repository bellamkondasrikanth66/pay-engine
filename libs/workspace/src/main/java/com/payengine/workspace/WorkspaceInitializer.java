package com.payengine.workspace;

/**
 * Creates what a service needs in every new workspace. It runs in the transaction that registers
 * the workspace, and for that workspace.
 */
public interface WorkspaceInitializer {

    void initialize();
}
