package com.lifescript.scheduler;

import com.lifescript.model.Plan;
import com.lifescript.model.Task;
import com.lifescript.model.TimeRange;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

// What every scheduler places tasks with: candidate starts and the breaks after tasks.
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

    // The task break, otherwise the global break.
    public static Duration breakAfter(Task task, Plan plan) {
        Duration taskBreak = task.taskBreak();
        return taskBreak != null ? taskBreak : plan.globalBreak();
    }

    // Zero without one. A task break must fit in free time too; the global break may run into unavailable time.
    public static Duration taskBreak(Task task) {
        Duration taskBreak = task.taskBreak();
        return taskBreak != null ? taskBreak : Duration.ZERO;
    }
}
