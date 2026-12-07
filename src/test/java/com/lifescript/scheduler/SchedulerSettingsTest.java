package com.lifescript.scheduler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SchedulerSettingsTest {

    private static final Duration BUFFER = Duration.ofHours(2);

    @Test
    void defaults() {
        assertEquals(new SchedulerSettings(BUFFER, Duration.ofMinutes(15)), SchedulerSettings.DEFAULTS);
    }

    @Test
    void zeroBuffer_isAllowed() {
        assertDoesNotThrow(() -> new SchedulerSettings(Duration.ZERO, Duration.ofMinutes(15)));
    }

    @Test
    void negativeBuffer_isRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new SchedulerSettings(Duration.ofMinutes(-1), Duration.ofMinutes(15)));
    }

    @Test
    void nulls_areRejected() {
        assertThrows(NullPointerException.class, () -> new SchedulerSettings(null, Duration.ofMinutes(15)));
        assertThrows(NullPointerException.class, () -> new SchedulerSettings(BUFFER, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT15M", "PT20M", "PT30M", "PT60M"})
    void stepsThatDivideAnHour_areAllowed(String step) {
        assertDoesNotThrow(() -> new SchedulerSettings(BUFFER, Duration.parse(step)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-15M", "PT10M", "PT45M", "PT90M", "PT15M30S", "PT15M0.5S"})
    void otherSteps_areRejected(String step) {
        assertThrows(IllegalArgumentException.class, () -> new SchedulerSettings(BUFFER, Duration.parse(step)));
    }
}
