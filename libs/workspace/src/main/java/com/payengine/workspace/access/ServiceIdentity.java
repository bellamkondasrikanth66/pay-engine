package com.payengine.workspace.access;

/** What this service proves its own identity with. */
record ServiceIdentity(String name, String secret) {

    /** Keeps the secret out of logs. */
    @Override
    public String toString() {
        return name;
    }
}
