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
    public static String dependencyFailedReason(String dependency) {
        return "depends on '" + dependency + "', which couldn't be scheduled";
    }

    // Why no start at all was possible, e.g. "no free slot long enough after 'research' ends and ending by ...".
    public static String noSlotReason(TaskOccurrence occurrence, int strictRest) {
        List<String> dependencies = occurrence.task().dependencies();
        StringBuilder reason = new StringBuilder("no free slot long enough");
        if (strictRest > 0) {
            reason.append(" for it and its ").append(Durations.format(Duration.ofSeconds(strictRest))).append(" break");
        }
        if (occurrence.date() != null) {
            return reason.append(" on ").append(occurrence.date()).toString();
        }
        if (!dependencies.isEmpty()) {
            reason.append(" after ").append(dependencies.stream().map(name -> "'" + name + "'").collect(Collectors.joining(", ")))
                    .append(dependencies.size() == 1 ? " ends" : " end");
        }
        if (occurrence.hardEnd() != null) {
            reason.append(dependencies.isEmpty() ? "" : " and").append(" ending by ")
                    .append(occurrence.hardEnd().toLocalDate()).append(' ').append(occurrence.hardEnd().toLocalTime());
            if (!occurrence.name().equals(occurrence.deadlineSetBy())) {
                reason.append(", so that '").append(occurrence.deadlineSetBy())
                        .append("' (which depends on it) can meet its deadline");
            }
        }
        if (dependencies.isEmpty() && occurrence.hardEnd() == null) {
            reason.append(" in the period");
        }
        return reason.toString();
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
