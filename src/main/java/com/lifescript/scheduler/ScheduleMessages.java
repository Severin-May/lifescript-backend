package com.lifescript.scheduler;

import com.lifescript.model.Durations;
import com.lifescript.model.Plan;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

// The wording of unscheduled reasons and warnings, shared by every scheduler.
public final class ScheduleMessages {

    private ScheduleMessages() {
    }

    public static String bumpedReason(String byTask) {
        return "moved out to make room for '" + byTask + "' (higher priority), and no other slot was free";
    }

    public static String dependencyFailedReason(String dependency) {
        return "depends on '" + dependency + "', which couldn't be scheduled";
    }

    // Why no start at all was possible, e.g. "no free slot long enough after 'research' ends and ending by ...".
    // latestEnd: the most lenient end limit that was tried. notBefore: nothing can be placed earlier, so a deadline
    // at or before it has already passed.
    public static String noSlotReason(TaskOccurrence occurrence, Duration taskBreak, LocalDateTime latestEnd,
                                      LocalDateTime notBefore) {
        if (occurrence.deadlineSetBy() != null && !latestEnd.isAfter(notBefore)) {
            return passedDeadlineReason(occurrence, latestEnd);
        }
        List<String> dependencies = occurrence.task().dependencies();
        StringBuilder reason = new StringBuilder("no free slot long enough");
        if (!taskBreak.isZero()) {
            reason.append(" for it and its ").append(Durations.format(taskBreak)).append(" break");
        }
        if (occurrence.date() != null) {
            return reason.append(" on ").append(occurrence.date()).toString();
        }
        if (!dependencies.isEmpty()) {
            reason.append(" after ").append(dependencies.stream().map(name -> "'" + name + "'").collect(Collectors.joining(", ")))
                    .append(dependencies.size() == 1 ? " ends" : " end");
        }
        if (latestEnd != null) {
            reason.append(dependencies.isEmpty() ? "" : " and").append(" ending by ")
                    .append(latestEnd.toLocalDate()).append(' ').append(latestEnd.toLocalTime());
            if (!occurrence.name().equals(occurrence.deadlineSetBy())) {
                reason.append(", so that '").append(occurrence.deadlineSetBy())
                        .append("' (which depends on it) can meet its deadline");
            }
        }
        if (dependencies.isEmpty() && latestEnd == null) {
            reason.append(" in the period");
        }
        return reason.toString();
    }

    // For a global break cut short as a last resort, e.g. "only 5m break after 'standup'".
    public static String shortBreakWarning(String name, Duration kept) {
        return kept.isZero() ? "no break after '" + name + "'"
                : "only " + Durations.format(kept) + " break after '" + name + "'";
    }

    private static String passedDeadlineReason(TaskOccurrence occurrence, LocalDateTime latestEnd) {
        String end = latestEnd.toLocalDate() + " " + latestEnd.toLocalTime();
        if (occurrence.name().equals(occurrence.deadlineSetBy())) {
            return "its deadline (" + end + ") has already passed";
        }
        return "it had to end by " + end + " so that '" + occurrence.deadlineSetBy()
                + "' (which depends on it) could meet its deadline, and that time has passed";
    }

    // For a task that ends inside its deadline buffer, e.g. "ends at 15:30, only 1h30m before its deadline at 17:00".
    public static String closeToDeadlineWarning(Plan plan, TaskOccurrence occurrence, LocalDateTime end) {
        LocalDateTime deadline = plan.tasks().stream().filter(task -> task.name().equals(occurrence.deadlineSetBy()))
                .findFirst().orElseThrow().deadline();
        String deadlineText = deadline.toLocalDate().equals(end.toLocalDate())
                ? deadline.toLocalTime().toString() : deadline.toLocalDate() + " " + deadline.toLocalTime();
        String ends = "ends at " + end.toLocalTime();
        if (!occurrence.name().equals(occurrence.deadlineSetBy())) {
            return ends + ", which leaves little time for '" + occurrence.deadlineSetBy()
                    + "' (which depends on it) before its deadline at " + deadlineText;
        }
        Duration gap = Duration.between(end, deadline);
        return gap.isZero() ? "ends right at its deadline at " + deadlineText
                : ends + ", only " + Durations.format(gap) + " before its deadline at " + deadlineText;
    }
}
