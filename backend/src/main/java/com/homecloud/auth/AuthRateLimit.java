package com.homecloud.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

final class AuthRateLimit {
    private static final int WINDOW_SECONDS = 60;
    private static final int MAX_KEYS = 10_000;
    private final Clock clock;
    private final Map<String, Bucket> csrfPeers = new LinkedHashMap<>();
    private final Map<String, Bucket> loginPeers = new LinkedHashMap<>();
    private final Map<String, Bucket> loginPairs = new LinkedHashMap<>();
    private final Map<String, Bucket> loginAccounts = new LinkedHashMap<>();
    private final Map<String, Bucket> registrationPeers = new LinkedHashMap<>();
    private Instant lastSeen = Instant.MIN;

    AuthRateLimit(Clock clock) {
        this.clock = clock;
    }

    synchronized void loginPeer(String peer) {
        consume(loginPeers, peer, 30);
    }

    synchronized void loginAccount(String peer, String username) {
        consume(loginPairs, peer + ":" + username, 10);
        consume(loginAccounts, username, 100);
    }

    synchronized void register(String peer) {
        consume(registrationPeers, peer, 10);
    }

    synchronized void bootstrapCsrf(String peer) {
        consume(csrfPeers, peer, 30);
    }

    private void consume(Map<String, Bucket> buckets, String key, int limit) {
        Instant observed = clock.instant();
        if (observed.isAfter(lastSeen)) {
            lastSeen = observed;
        }
        Instant now = lastSeen;
        // Fixed windows expire in insertion order. Updating a count keeps that order.
        var entries = buckets.values().iterator();
        while (entries.hasNext()) {
            if (now.isBefore(entries.next().until())) {
                break;
            }
            entries.remove();
        }
        Bucket previous = buckets.get(key);
        if (previous == null && buckets.size() >= MAX_KEYS) {
            throw tooManyRequests(now, buckets.values().iterator().next().until());
        }
        if (previous == null) {
            buckets.put(key, new Bucket(now.plusSeconds(WINDOW_SECONDS), 1));
        } else if (previous.attempts() >= limit) {
            throw tooManyRequests(now, previous.until());
        } else {
            buckets.put(key, new Bucket(previous.until(), previous.attempts() + 1));
        }
    }

    private static AuthError tooManyRequests(Instant now, Instant until) {
        Duration remaining = Duration.between(now, until);
        return AuthError.rateLimited(remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1));
    }

    private record Bucket(Instant until, int attempts) {
    }
}
