package com.lifescript.model;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

// deadline and note: null if not given. repeatDays empty = happens once.
// taskBreak: kept free after this task instead of the global break; null = the global break.
public record Task(String name, Duration duration, Priority priority, EnergyLevel effort, LocalDateTime deadline,
                   List<DayOfWeek> repeatDays, List<String> dependencies, String note, Duration taskBreak) {

    public Task {
        repeatDays = List.copyOf(repeatDays);
        dependencies = List.copyOf(dependencies);
    }
}
