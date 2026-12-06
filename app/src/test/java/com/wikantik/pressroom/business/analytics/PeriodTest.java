package com.wikantik.pressroom.business.analytics;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link Period#of} accepts {@code 24h} and {@code <N>d} for 1 to 365 days and
 * refuses everything else. Characterisation test: written before the
 * refactor, passes against the old code.
 */
class PeriodTest {

    @Test
    void theLastAcceptedDayCountIs365() {
        assertEquals(Duration.ofDays(365), Period.of("365d").length());
        assertEquals("365d", Period.of("365d").key());
        assertEquals(Duration.ofDays(1), Period.of("1d").length());
    }

    @Test
    void anythingElseIsNotAPeriod() {
        for (String bad : new String[] {null, "", "366d", "0d", "07d", "1000d", "7", "7D", "24H"}) {
            assertThrows(IllegalArgumentException.class, () -> Period.of(bad), String.valueOf(bad));
        }
    }
}
