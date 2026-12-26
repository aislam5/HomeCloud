package com.homecloud.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AuthRateLimitTest {
    @Test
    void separatesBudgetsAndExpiresThemAtTheWindowBoundary() {
        TestClock clock = new TestClock();
        AuthRateLimit limit = new AuthRateLimit(clock);
        for (int attempt = 0; attempt < 10; attempt++) {
            limit.loginAccount("peer", "alice");
            limit.register("peer");
        }
        for (int attempt = 0; attempt < 30; attempt++) {
            limit.loginPeer("peer");
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(AuthError.class, () -> limit.loginAccount("peer", "alice")).status);
        assertThrows(AuthError.class, () -> limit.loginPeer("peer"));
        assertThrows(AuthError.class, () -> limit.register("peer"));
        limit.loginAccount("peer", "bob");
        limit.loginAccount("other", "alice");
        limit.loginPeer("other");
        clock.now = clock.now.plusSeconds(60);
        limit.loginAccount("peer", "alice");
        limit.loginPeer("peer");
        limit.register("peer");
    }

    @Test
    void sweepsExpiredKeysAtCapacityWithoutBlockingOtherActions() {
        TestClock clock = new TestClock();
        AuthRateLimit limit = new AuthRateLimit(clock);
        for (int key = 0; key < 10_000; key++) {
            limit.loginPeer("peer-" + key);
        }
        clock.now = clock.now.plusMillis(59_001);
        assertEquals(1, assertThrows(AuthError.class, () -> limit.loginPeer("new")).retryAfterSeconds);
        limit.loginPeer("peer-0");
        limit.bootstrapCsrf("new");
        limit.register("new");
        clock.now = clock.now.plusMillis(999);
        limit.loginPeer("new");
    }

    @Test
    void limitsAnAccountAcrossPeersAtTheHigherBudget() {
        AuthRateLimit limit = new AuthRateLimit(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int key = 0; key < 100; key++) {
            limit.loginAccount("peer-" + key, "alice");
        }
        assertThrows(AuthError.class, () -> limit.loginAccount("new", "alice"));
        limit.loginAccount("new", "bob");
    }

    private static final class TestClock extends Clock {
        private Instant now = Instant.EPOCH;

        @Override
        public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }

        @Override
        public Instant instant() { return now; }
    }
}
