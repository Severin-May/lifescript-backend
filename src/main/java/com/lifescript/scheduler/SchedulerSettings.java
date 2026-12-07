package com.lifescript.scheduler;

import java.time.Duration;
import java.util.Objects;

// deadlineBuffer is soft: a task may end later if that's the only way to meet its deadline.
// startStep divides an hour, so starts line up with the clock (:00, :15, ...).
public record SchedulerSettings(Duration deadlineBuffer, Duration startStep) {

    public static final SchedulerSettings DEFAULTS =
            new SchedulerSettings(Duration.ofHours(2), Duration.ofMinutes(15));

    public SchedulerSettings {
        Objects.requireNonNull(deadlineBuffer, "deadlineBuffer");
        Objects.requireNonNull(startStep, "startStep");
        if (deadlineBuffer.isNegative()) {
            throw new IllegalArgumentException("deadlineBuffer can't be negative: " + deadlineBuffer);
        }
        long minutes = startStep.toMinutes();
        if (startStep.toSecondsPart() != 0 || startStep.toNanosPart() != 0
                || minutes < 15 || minutes > 60 || 60 % minutes != 0) {
            throw new IllegalArgumentException("startStep must be 15m, 20m, 30m or 60m: " + startStep);
        }
    }
}
