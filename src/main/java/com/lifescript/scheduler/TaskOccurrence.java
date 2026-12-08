package com.lifescript.scheduler;

import com.lifescript.model.Task;

import java.time.LocalDate;
import java.time.LocalDateTime;

// date: the only day a repeating copy may go on; null for a one-off task.
// End limits, null = none: with the buffer (preferredEnd), without (hardEnd), and lastResortEnd, which only
// leaves room for task breaks before a dependent (global breaks may be cut).
// deadlineSetBy: whose own deadline they come from (this task or one depending on it); null if none.
public record TaskOccurrence(Task task, LocalDate date, LocalDateTime preferredEnd, LocalDateTime hardEnd,
                             LocalDateTime lastResortEnd, String deadlineSetBy) {

    public String name() {
        return task.name();
    }
}
