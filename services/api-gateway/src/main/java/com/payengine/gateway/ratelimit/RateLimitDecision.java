package com.payengine.gateway.ratelimit;

import java.time.Duration;

/**
 * @param burst the most requests that can be saved up
 * @param remaining how many more are possible right now
 * @param availableIn when at least one is possible; zero if there is one already
 * @param fullIn when the whole burst is possible again
 */
record RateLimitDecision(boolean allowed, int burst, long remaining, Duration availableIn, Duration fullIn) {
}
