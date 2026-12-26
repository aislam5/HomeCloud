package com.homecloud.auth;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

final class AuthRateLimit {
    static final int WINDOW_SECONDS = 60;
    private static final int MAX_KEYS = 10_000;
    private final Clock clock;
    private final Map<String, Bucket> buckets = new HashMap<>();
    private Instant nextSweep = Instant.MIN;

    AuthRateLimit(Clock clock) {
        this.clock = clock;
    }

    synchronized void loginPeer(String peer) {
        consume("login-ip:" + peer, 30);
    }

    synchronized void loginAccount(String username) {
        consume("login-user:" + username, 10);
    }

    synchronized void register(String peer) {
        consume("register-ip:" + peer, 10);
    }

    private void consume(String key, int limit) {
        Instant now = clock.instant();
        if (!now.isBefore(nextSweep)) {
            buckets.values().removeIf(bucket -> !now.isBefore(bucket.until()));
            nextSweep = now.plusSeconds(WINDOW_SECONDS);
        }
        Bucket previous = buckets.get(key);
        if (previous == null && buckets.size() >= MAX_KEYS) {
            throw tooManyRequests();
        }
        if (previous == null || !now.isBefore(previous.until())) {
            buckets.put(key, new Bucket(now.plusSeconds(WINDOW_SECONDS), 1));
        } else if (previous.attempts() >= limit) {
            throw tooManyRequests();
        } else {
            buckets.put(key, new Bucket(previous.until(), previous.attempts() + 1));
        }
    }

    private static AuthError tooManyRequests() {
        return new AuthError(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again shortly.");
    }

    private record Bucket(Instant until, int attempts) {
    }
}
