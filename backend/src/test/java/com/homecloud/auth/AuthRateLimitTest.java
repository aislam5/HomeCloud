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
            limit.loginAccount("alice");
            limit.register("peer");
        }
        for (int attempt = 0; attempt < 30; attempt++) {
            limit.loginPeer("peer");
        }
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,
                assertThrows(AuthError.class, () -> limit.loginAccount("alice")).status);
        assertThrows(AuthError.class, () -> limit.loginPeer("peer"));
        assertThrows(AuthError.class, () -> limit.register("peer"));
        limit.loginAccount("bob");
        limit.loginPeer("other");
        clock.now = clock.now.plusSeconds(60);
        limit.loginAccount("alice");
        limit.loginPeer("peer");
        limit.register("peer");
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
