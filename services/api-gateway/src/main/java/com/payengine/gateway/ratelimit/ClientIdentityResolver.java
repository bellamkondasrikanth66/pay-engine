package com.payengine.gateway.ratelimit;

import org.springframework.web.server.ServerWebExchange;

/** Decides whose quota a request uses. Users can replace addresses once they can sign in. */
interface ClientIdentityResolver {

    /** @return a short value that the client cannot choose freely */
    String resolve(ServerWebExchange exchange);
}
