package com.lifescript.planning;

import com.lifescript.scheduler.SchedulerSettings;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

// algorithm: greedy, csp or hybrid. timeLimit: how long csp and hybrid may search (greedy needs none).
// startStep and deadlineBuffer: see SchedulerSettings; unset = its defaults.
@ConfigurationProperties(prefix = "lifescript.scheduler")
public record SchedulerProperties(String algorithm, Duration timeLimit, Duration startStep, Duration deadlineBuffer) {

    public SchedulerProperties {
        algorithm = algorithm == null ? "greedy" : algorithm;
        timeLimit = timeLimit == null ? Duration.ofSeconds(2) : timeLimit;
        startStep = startStep == null ? SchedulerSettings.DEFAULTS.startStep() : startStep;
        deadlineBuffer = deadlineBuffer == null ? SchedulerSettings.DEFAULTS.deadlineBuffer() : deadlineBuffer;
    }

    // Throws on invalid values, so a bad config stops the app at startup.
    public SchedulerSettings settings() {
        return new SchedulerSettings(deadlineBuffer, startStep);
    }
}
