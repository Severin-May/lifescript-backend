package com.lifescript.scheduler;

import com.lifescript.model.Event;
import com.lifescript.model.Plan;
import com.lifescript.model.Routine;
import com.lifescript.model.TimeRange;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

// Collects a schedule. Breaks are worked out in build(): a later task may shorten an earlier break.
public final class ScheduleBuilder {

    private final Duration globalBreak;
    private final Map<LocalDate, List<ScheduleEntry>> days = new TreeMap<>();
    private final Map<ScheduleEntry, Duration> taskBreaks = new IdentityHashMap<>();
    private final List<UnscheduledTask> unscheduled = new ArrayList<>();
    private final List<ScheduleWarning> warnings = new ArrayList<>();

    public ScheduleBuilder(Plan plan) {
        globalBreak = plan.globalBreak();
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
    }

    public void addTask(LocalDate date, TaskOccurrence occurrence, TimeRange time, Duration breakAfter) {
        ScheduleEntry entry = new ScheduleEntry(EntryType.TASK, occurrence.name(), time, occurrence.task().note());
        days.get(date).add(entry);
        taskBreaks.put(entry, breakAfter);
    }

    public void addUnscheduled(TaskOccurrence occurrence, String reason) {
        unscheduled.add(new UnscheduledTask(occurrence.name(), occurrence.date(), reason, occurrence.task().note()));
    }

    public void addWarning(TaskOccurrence occurrence, LocalDate date, String message) {
        warnings.add(new ScheduleWarning(occurrence.name(), date, message));
    }

    // Two routines/events side by side aren't warned about.
    public Schedule build() {
        Map<LocalDate, List<ScheduleEntry>> withBreaks = new TreeMap<>();
        List<ScheduleWarning> allWarnings = new ArrayList<>(warnings);
        days.forEach((date, entries) -> {
            List<ScheduleEntry> inOrder = entries.stream()
                    .sorted(Comparator.comparing(entry -> entry.timeRange().startTime())).toList();
            List<ScheduleEntry> day = new ArrayList<>(inOrder);
            for (int i = 0; i < inOrder.size(); i++) {
                ScheduleEntry entry = inOrder.get(i);
                ScheduleEntry next = i + 1 < inOrder.size() ? inOrder.get(i + 1) : null;
                boolean isTask = entry.type() == EntryType.TASK;
                Duration breakAfter = isTask ? taskBreaks.get(entry) : globalBreak;
                Duration kept = next == null ? breakAfter : min(breakAfter, Duration.ofSeconds(
                        next.timeRange().startTime().toSecondOfDay() - entry.timeRange().endSecondOfDay()));
                if (isTask) {
                    breakRange(entry.timeRange(), kept)
                            .ifPresent(range -> day.add(new ScheduleEntry(EntryType.BREAK, entry.name(), range, null)));
                }
                if (kept.compareTo(breakAfter) < 0 && (isTask || next.type() == EntryType.TASK)) {
                    allWarnings.add(new ScheduleWarning(entry.name(), date, ScheduleMessages.shortBreakWarning(entry.name(), kept)));
                }
            }
            withBreaks.put(date, day);
        });
        return new Schedule(withBreaks, unscheduled, allWarnings);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    // Where the break after a task goes. Empty without a break, or when the task ends at midnight.
    static Optional<TimeRange> breakRange(TimeRange task, Duration length) {
        int start = task.endSecondOfDay();
        int end = (int) Math.min(TimeRange.SECONDS_PER_DAY, start + length.toSeconds());
        return end > start ? Optional.of(TimeRange.ofSeconds(start, end)) : Optional.empty();
    }
}
