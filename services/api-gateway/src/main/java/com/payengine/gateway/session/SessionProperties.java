package com.payengine.gateway.session;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How long sessions last is decided by the account service, which manages their workspaces.
 *
 * @param secureCookie whether browsers send the cookie over HTTPS only
 */
@ConfigurationProperties("payengine.gateway.sessions")
record SessionProperties(boolean secureCookie) {
}
