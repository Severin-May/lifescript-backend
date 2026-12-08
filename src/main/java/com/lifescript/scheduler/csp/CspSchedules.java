package com.lifescript.scheduler.csp;

import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.Schedule;
import com.lifescript.scheduler.ScheduleBuilder;
import com.lifescript.scheduler.ScheduleMessages;
import com.lifescript.scheduler.TaskOccurrence;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

// Turns any CSP solver's solution into the same Schedule the greedy scheduler returns.
final class CspSchedules {

    private CspSchedules() {
    }

    static Schedule toSchedule(CspProblem problem, CspSolution solution) {
        ScheduleBuilder schedule = new ScheduleBuilder(problem.plan());
        List<CspProblem.Item> items = problem.items();

        for (int i = 0; i < items.size(); i++) {
            CspProblem.Item item = items.get(i);
            TaskOccurrence occurrence = item.occurrence();
            if (!solution.isPlaced(i)) {
                schedule.addUnscheduled(occurrence, reason(problem, solution, i));
                continue;
            }
            int start = solution.starts()[i];
            LocalDate date = problem.dateOf(start);
            TimeRange time = problem.timeOf(start, item.duration());
            schedule.addTask(date, occurrence, time, Duration.ofMinutes(item.breakAfter()));
            // Inside the deadline buffer: only when nothing better was possible, as the cost prefers ending before it.
            LocalDateTime end = time.endOn(date);
            if (occurrence.preferredEnd() != null && end.isAfter(occurrence.preferredEnd())) {
                schedule.addWarning(occurrence, date, ScheduleMessages.closeToDeadlineWarning(problem.plan(), occurrence, end));
            }
        }
        return schedule.build();
    }

    // Like the greedy scheduler: a missing dependency first, then no possible start at all.
    private static String reason(CspProblem problem, CspSolution solution, int index) {
        CspProblem.Item item = problem.items().get(index);
        for (int dependency : item.dependencies()) {
            if (!solution.isPlaced(dependency)) {
                return ScheduleMessages.dependencyFailedReason(problem.items().get(dependency).occurrence().name());
            }
        }
        if (item.starts().length == 0) {
            return ScheduleMessages.noSlotReason(item.occurrence(), Duration.ofMinutes(item.taskBreak()),
                    item.occurrence().lastResortEnd(), problem.notBefore());
        }
        return "didn't fit together with the other tasks";
    }
}
