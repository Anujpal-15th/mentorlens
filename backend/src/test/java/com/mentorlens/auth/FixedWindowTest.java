package com.mentorlens.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class FixedWindowTest {

    @Test
    void concurrentCallsNeverPassTheLimit() throws InterruptedException {
        var window = new FixedWindow<String>(50, () -> 0);
        var allowed = new AtomicInteger();
        var pool = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 1000; i++) {
            pool.execute(() -> {
                if (window.allow("k")) allowed.incrementAndGet();
            });
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(allowed.get()).isEqualTo(50);
    }

    @Test
    void aClockSetBackDoesNotKeepTheWindowShut() {
        var clock = new AtomicLong(10 * FixedWindow.WINDOW_MILLIS);
        var window = new FixedWindow<String>(1, clock::get);
        assertThat(window.allow("k")).isTrue();
        assertThat(window.allow("k")).isFalse();
        clock.set(0);
        assertThat(window.allow("k")).isTrue();
    }
}
