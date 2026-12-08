package com.lifescript.scheduler;

import com.lifescript.model.Plan;
import com.lifescript.model.Task;
import com.lifescript.model.TimeRange;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

// The rules every schedule must follow, whichever algorithm made it. Checks the result only, not how it was found.
public final class ScheduleRules {

    private ScheduleRules() {
    }

    // A one-off task's key has no date; a repeating copy's key has its day.
    private record Key(String name, LocalDate date) {
    }

    private record Placed(LocalDate date, ScheduleEntry entry) {
        LocalDateTime start() {
            return date.atTime(entry.timeRange().startTime());
        }

        LocalDateTime end() {
            return entry.timeRange().endOn(date);
        }
    }

    public static void assertFollowsTheRules(Plan plan, LocalDateTime now, Schedule schedule) {
        Map<String, Task> tasks = new HashMap<>();
        plan.tasks().forEach(task -> tasks.put(task.name(), task));
        Map<Key, Placed> placed = placedTasks(schedule, tasks);

        LocalDateTime notBefore = Placements.roundUpToStep(now, SchedulerSettings.DEFAULTS.startStep());
        everyOccurrenceIsPlacedOrUnscheduledOnce(plan, notBefore, schedule, placed);
        tasksAreInFreeTime(plan, notBefore, placed, tasks);
        neighboursKeepTheEarlierOnesBreak(plan, schedule, tasks);
        breaksFollowTheirTasks(plan, schedule, tasks);
        dependenciesEndFirst(placed, tasks);
    }

    private static Map<Key, Placed> placedTasks(Schedule schedule, Map<String, Task> tasks) {
        Map<Key, Placed> placed = new HashMap<>();
        schedule.days().forEach((date, entries) -> entries.stream().filter(e -> e.type() == EntryType.TASK).forEach(entry -> {
            Task task = tasks.get(entry.name());
            Key key = new Key(entry.name(), task.repeatDays().isEmpty() ? null : date);
            if (placed.put(key, new Placed(date, entry)) != null) {
                fail("Placed twice: " + key);
            }
        }));
        return placed;
    }

    private static void everyOccurrenceIsPlacedOrUnscheduledOnce(Plan plan, LocalDateTime notBefore, Schedule schedule,
                                                                 Map<Key, Placed> placed) {
        Set<Key> expected = new HashSet<>();
        for (TaskOccurrence occurrence : TaskOccurrences.of(plan, SchedulerSettings.DEFAULTS, notBefore)) {
            expected.add(new Key(occurrence.name(), occurrence.date()));
        }
        List<Key> seen = new ArrayList<>(placed.keySet());
        schedule.unscheduled().forEach(u -> seen.add(new Key(u.name(), u.date())));
        assertEquals(expected.size(), seen.size(), () -> "Placed or unscheduled more than once: " + seen);
        assertEquals(expected, new HashSet<>(seen), "Every task (each copy of a repeating one) placed or unscheduled");
    }

    // Inside one free range (availability minus routines and events, not before now); a task's own break must be
    // free too. Breaks next to routines and events: see neighboursKeepTheEarlierOnesBreak.
    private static void tasksAreInFreeTime(Plan plan, LocalDateTime notBefore, Map<Key, Placed> placed, Map<String, Task> tasks) {
        Map<LocalDate, List<TimeRange>> free = AvailableTime.of(plan, notBefore);
        for (Placed task : placed.values()) {
            Duration taskBreak = Optional.ofNullable(tasks.get(task.entry().name()).taskBreak()).orElse(Duration.ZERO);
            int start = task.entry().timeRange().startTime().toSecondOfDay();
            long end = task.entry().timeRange().endSecondOfDay() + taskBreak.toSeconds();
            boolean inside = free.get(task.date()).stream()
                    .anyMatch(range -> range.startTime().toSecondOfDay() <= start && end <= range.endSecondOfDay());
            assertTrue(inside, () -> task.entry().name() + " on " + task.date() + " " + task.entry().timeRange()
                    + " is not inside free time " + free.get(task.date()));
        }
    }

    // Breaks only come after things: on each day, the next task, routine or event starts at least the earlier one's
    // break after it ends (a task's break, otherwise the global break; the global break after a routine or event).
    // A break ends at midnight. A global break may be shorter, as a last resort, but then the schedule says so; a
    // task break never. Two routines/events next to each other aren't any scheduler's doing, so not checked.
    private static void neighboursKeepTheEarlierOnesBreak(Plan plan, Schedule schedule, Map<String, Task> tasks) {
        schedule.days().forEach((date, entries) -> {
            List<ScheduleEntry> inOrder = withoutBreaks(entries);
            for (int i = 1; i < inOrder.size(); i++) {
                ScheduleEntry earlier = inOrder.get(i - 1);
                ScheduleEntry later = inOrder.get(i);
                if (earlier.type() != EntryType.TASK && later.type() != EntryType.TASK) {
                    continue;
                }
                Task earlierTask = earlier.type() == EntryType.TASK ? tasks.get(earlier.name()) : null;
                Duration breakAfter = earlierTask != null ? breakAfter(plan, earlierTask) : plan.globalBreak();
                long freeFrom = Math.min(TimeRange.SECONDS_PER_DAY, earlier.timeRange().endSecondOfDay() + breakAfter.toSeconds());
                long gap = later.timeRange().startTime().toSecondOfDay() - earlier.timeRange().endSecondOfDay();
                assertTrue(gap >= 0, () -> later.name() + " " + later.timeRange() + " overlaps " + earlier.name() + " on " + date);
                if (later.timeRange().startTime().toSecondOfDay() >= freeFrom) {
                    continue;
                }
                assertTrue(earlierTask == null || earlierTask.taskBreak() == null, () -> later.name() + " "
                        + later.timeRange() + " cuts the task break of " + earlier.name() + " " + earlier.timeRange() + " on " + date);
                ScheduleWarning warning = new ScheduleWarning(earlier.name(), date,
                        ScheduleMessages.shortBreakWarning(earlier.name(), Duration.ofSeconds(gap)));
                assertTrue(schedule.warnings().contains(warning), () -> later.name() + " " + later.timeRange()
                        + " is too close to " + earlier.name() + " " + earlier.timeRange() + " on " + date + " with no warning");
            }
        });
    }

    private static List<ScheduleEntry> withoutBreaks(List<ScheduleEntry> entries) {
        return entries.stream().filter(e -> e.type() != EntryType.BREAK)
                .sorted(Comparator.comparing(e -> e.timeRange().startTime())).toList();
    }

    // Exactly one BREAK right after each task that has a break, up to the next entry and midnight; no others.
    private static void breaksFollowTheirTasks(Plan plan, Schedule schedule, Map<String, Task> tasks) {
        schedule.days().forEach((date, entries) -> {
            List<ScheduleEntry> inOrder = withoutBreaks(entries);
            List<ScheduleEntry> expected = new ArrayList<>();
            for (int i = 0; i < inOrder.size(); i++) {
                ScheduleEntry entry = inOrder.get(i);
                if (entry.type() != EntryType.TASK) {
                    continue;
                }
                Duration length = breakAfter(plan, tasks.get(entry.name()));
                if (i + 1 < inOrder.size()) {
                    long gap = inOrder.get(i + 1).timeRange().startTime().toSecondOfDay() - entry.timeRange().endSecondOfDay();
                    length = Duration.ofSeconds(Math.min(length.toSeconds(), gap));
                }
                ScheduleBuilder.breakRange(entry.timeRange(), length)
                        .ifPresent(range -> expected.add(new ScheduleEntry(EntryType.BREAK, entry.name(), range, null)));
            }
            List<ScheduleEntry> actual = entries.stream().filter(e -> e.type() == EntryType.BREAK).toList();
            assertEquals(new HashSet<>(expected), new HashSet<>(actual), "Breaks on " + date);
        });
    }

    private static void dependenciesEndFirst(Map<Key, Placed> placed, Map<String, Task> tasks) {
        for (Map.Entry<Key, Placed> entry : placed.entrySet()) {
            for (String dependency : tasks.get(entry.getKey().name()).dependencies()) {
                Placed before = placed.get(new Key(dependency, null));
                assertTrue(before != null, () -> entry.getKey().name() + " is placed but its dependency " + dependency + " isn't");
                assertTrue(!before.end().isAfter(entry.getValue().start()),
                        () -> entry.getKey().name() + " starts before its dependency " + dependency + " ends");
            }
        }
    }

    private static Duration breakAfter(Plan plan, Task task) {
        return task.taskBreak() != null ? task.taskBreak() : plan.globalBreak();
    }
}
