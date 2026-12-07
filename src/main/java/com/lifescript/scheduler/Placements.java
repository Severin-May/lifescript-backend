package com.lifescript.scheduler;

import com.lifescript.model.Event;
import com.lifescript.model.Plan;
import com.lifescript.model.Routine;
import com.lifescript.model.TimeRange;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

// What every scheduler places tasks with: candidate starts, rests, and the fixed entries each day starts from.
public final class Placements {

    private Placements() {
    }

    // The range's own start, then every step on the clock (seconds of the day).
    public static List<Integer> candidateStarts(TimeRange range, int duration, int step) {
        int rangeStart = range.startTime().toSecondOfDay();
        int lastStart = range.endSecondOfDay() - duration;
        List<Integer> starts = new ArrayList<>();
        if (rangeStart <= lastStart) {
            starts.add(rangeStart);
        }
        for (int start = (rangeStart / step + 1) * step; start <= lastStart; start += step) {
            starts.add(start);
        }
        return starts;
    }

    // 15:07 -> 15:15 with a 15m step, so tasks start at tidy times.
    public static LocalDateTime roundUpToStep(LocalDateTime now, Duration step) {
        long seconds = step.toSeconds();
        long rounded = (now.toLocalTime().toSecondOfDay() + seconds - 1) / seconds * seconds;
        return now.toLocalDate().atStartOfDay().plusSeconds(rounded);
    }

    public static Duration restAfter(TaskOccurrence occurrence, Plan plan) {
        Duration own = occurrence.task().breakTime();
        return own != null ? own : plan.breakTime();
    }

    // A task's own break must fit in free time too; the plan's break may run into unavailable time.
    public static int strictRestSeconds(TaskOccurrence occurrence, Plan plan) {
        return occurrence.task().breakTime() != null ? (int) restAfter(occurrence, plan).toSeconds() : 0;
    }

    // Empty without a break, or when the task ends at midnight.
    public static Optional<TimeRange> breakAfter(TimeRange task, Duration breakTime) {
        int start = task.endSecondOfDay();
        int end = (int) Math.min(TimeRange.SECONDS_PER_DAY, start + breakTime.toSeconds());
        return end > start ? Optional.of(TimeRange.ofSeconds(start, end)) : Optional.empty();
    }

    // Every date of the period, with its routines and events; modifiable, for tasks to be added.
    public static Map<LocalDate, List<ScheduleEntry>> fixedCommitments(Plan plan) {
        Map<LocalDate, List<ScheduleEntry>> days = new TreeMap<>();
        for (LocalDate date : plan.period().dates()) {
            List<ScheduleEntry> entries = new ArrayList<>();
            for (Routine routine : plan.routines()) {
                if (routine.occursOn(date)) {
                    entries.add(new ScheduleEntry(EntryType.ROUTINE, routine.name(), routine.timeRange(), null));
                }
            }
            for (Event event : plan.events()) {
                if (event.occursOn(date)) {
                    entries.add(new ScheduleEntry(EntryType.EVENT, event.name(), event.timeRange(), event.note()));
                }
            }
            days.put(date, entries);
        }
        return days;
    }
}
