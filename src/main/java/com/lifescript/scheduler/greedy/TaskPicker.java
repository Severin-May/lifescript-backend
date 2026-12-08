package com.lifescript.scheduler.greedy;

import com.lifescript.model.Priority;
import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.DayCalendar;
import com.lifescript.scheduler.Placements;
import com.lifescript.scheduler.TaskOccurrence;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

// Picks greedy's next task after every placement: tight tasks first (least slack), otherwise highest priority.
final class TaskPicker {

    static final double TIGHT_SLACK_FACTOR = 1.5;

    private final List<TaskOccurrence> remaining;
    private final Map<TaskOccurrence, Integer> fileOrder = new IdentityHashMap<>();
    private final Set<String> picked = new HashSet<>();

    TaskPicker(List<TaskOccurrence> occurrences) {
        remaining = new ArrayList<>(occurrences);
        for (int i = 0; i < occurrences.size(); i++) {
            fileOrder.put(occurrences.get(i), i);
        }
    }

    boolean hasNext() {
        return !remaining.isEmpty();
    }

    // endOf: when each placed task ends.
    TaskOccurrence next(Map<LocalDate, DayCalendar> calendars, Map<String, LocalDateTime> endOf) {
        TaskOccurrence best = null;
        long bestSlack = 0;
        boolean bestTight = false;
        for (TaskOccurrence occurrence : remaining) {
            if (!picked.containsAll(occurrence.task().dependencies())) {
                continue;
            }
            long slack = slack(occurrence, calendars, endOf);
            boolean tight = slack < TIGHT_SLACK_FACTOR * occurrence.task().duration().toSeconds();
            if (best == null || comesBefore(occurrence, slack, tight, best, bestSlack, bestTight)) {
                best = occurrence;
                bestSlack = slack;
                bestTight = tight;
            }
        }
        if (best == null) {
            throw new IllegalStateException("Dependency cycle; SemanticValidator should have rejected it");
        }
        remaining.remove(best);
        picked.add(best.name());
        return best;
    }

    private boolean comesBefore(TaskOccurrence a, long slackA, boolean tightA, TaskOccurrence b, long slackB, boolean tightB) {
        if (tightA != tightB) {
            return tightA;
        }
        if (tightA && slackA != slackB) {
            return slackA < slackB;
        }
        int byDeadline = BY_DEADLINE.compare(a, b);
        int byPriority = BY_PRIORITY.compare(a, b);
        int first = tightA ? byDeadline : byPriority;
        int second = tightA ? byPriority : byDeadline;
        if (first != 0) {
            return first < 0;
        }
        if (second != 0) {
            return second < 0;
        }
        return fileOrder.get(a) < fileOrder.get(b);
    }

    private static final Comparator<TaskOccurrence> BY_DEADLINE = Comparator.comparing(TaskPicker::deadline,
            Comparator.nullsLast(Comparator.<LocalDateTime>naturalOrder()));
    private static final Comparator<TaskOccurrence> BY_PRIORITY = Comparator.comparing(o -> o.task().priority(),
            Comparator.<Priority>naturalOrder());

    // A repeating copy's end of day isn't a deadline.
    private static LocalDateTime deadline(TaskOccurrence occurrence) {
        return occurrence.deadlineSetBy() != null ? occurrence.preferredEnd() : null;
    }

    // Usable free time between its dependencies' end and its hard deadline, minus its duration (seconds).
    private static long slack(TaskOccurrence occurrence, Map<LocalDate, DayCalendar> calendars,
                              Map<String, LocalDateTime> endOf) {
        long length = occurrence.task().duration().plus(Placements.taskBreak(occurrence.task())).toSeconds();
        LocalDateTime windowStart = occurrence.task().dependencies().stream().map(endOf::get)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        LocalDateTime windowEnd = occurrence.hardEnd();
        long usable = 0;
        for (Map.Entry<LocalDate, DayCalendar> day : calendars.entrySet()) {
            LocalDate date = day.getKey();
            if (occurrence.date() != null && !occurrence.date().equals(date)) {
                continue;
            }
            for (TimeRange opening : day.getValue().openings(false)) {
                LocalDateTime start = date.atTime(opening.startTime());
                LocalDateTime end = opening.endOn(date);
                if (windowStart != null && start.isBefore(windowStart)) {
                    start = windowStart;
                }
                if (windowEnd != null && end.isAfter(windowEnd)) {
                    end = windowEnd;
                }
                long seconds = Duration.between(start, end).toSeconds();
                if (seconds >= length) {
                    usable += seconds;
                }
            }
        }
        return usable - occurrence.task().duration().toSeconds();
    }
}
