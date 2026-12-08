package com.lifescript.scheduler.greedy;

import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.DayCalendar;
import com.lifescript.scheduler.EnergyFitScore;
import com.lifescript.scheduler.EnergyMatch;
import com.lifescript.scheduler.Placements;
import com.lifescript.scheduler.Schedule;
import com.lifescript.scheduler.ScheduleBuilder;
import com.lifescript.scheduler.ScheduleMessages;
import com.lifescript.scheduler.Scheduler;
import com.lifescript.scheduler.SchedulerSettings;
import com.lifescript.scheduler.TaskOccurrence;
import com.lifescript.scheduler.TaskOccurrences;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

public class GreedyScheduler implements Scheduler {

    private final SchedulerSettings settings;

    public GreedyScheduler() {
        this(SchedulerSettings.DEFAULTS);
    }

    public GreedyScheduler(SchedulerSettings settings) {
        this.settings = settings;
    }

    @Override
    public Schedule schedule(Plan plan, LocalDateTime now) {
        return new Run(plan, Placements.roundUpToStep(now, settings.startStep())).schedule();
    }

    private record Placement(LocalDate date, TimeRange time, EnergyFitScore fit, Duration cut) {

        boolean isBetterThan(Placement other) {
            return other == null || fit.isBetterThan(other.fit);
        }

        boolean isBetterLastResortThan(Placement other) {
            if (other == null || fit.isBetterThan(other.fit)) {
                return true;
            }
            return !other.fit.isBetterThan(fit) && cut.compareTo(other.cut) < 0;
        }
    }

    private record Placed(LocalDate date, TimeRange time, Duration breakAfter, DayCalendar.Block block) {
    }

    // A slot freed by moving lower-priority tasks out. highest: the highest priority among them (enum ordinal).
    private record Bump(Placement placement, List<TaskOccurrence> blockers, int highest) {

        // Bump lower priorities, then fewer tasks, then the better slot.
        boolean isBetterThan(Bump other) {
            if (other == null) {
                return true;
            }
            if (highest != other.highest) {
                return highest > other.highest;
            }
            if (blockers.size() != other.blockers.size()) {
                return blockers.size() < other.blockers.size();
            }
            return placement.isBetterLastResortThan(other.placement);
        }
    }

    private record Unscheduled(TaskOccurrence occurrence, String reason) {
    }

    private final class Run {

        private final Plan plan;
        private final LocalDateTime notBefore;
        private final Map<LocalDate, DayCalendar> calendars;
        // Only one-off tasks can be dependencies.
        private final Map<String, LocalDateTime> endOf = new HashMap<>();
        private final Set<String> failed = new HashSet<>();
        private final Map<TaskOccurrence, Placed> placed = new LinkedHashMap<>();
        private final List<Unscheduled> unscheduled = new ArrayList<>();

        Run(Plan plan, LocalDateTime notBefore) {
            this.plan = plan;
            this.notBefore = notBefore;
            this.calendars = DayCalendar.forPeriod(plan, notBefore);
        }

        Schedule schedule() {
            TaskPicker picker = new TaskPicker(TaskOccurrences.of(plan, settings, notBefore));
            while (picker.hasNext()) {
                TaskOccurrence occurrence = picker.next(calendars, endOf);
                String failedDependency = occurrence.task().dependencies().stream()
                        .filter(failed::contains).findFirst().orElse(null);
                if (failedDependency != null) {
                    fail(occurrence, ScheduleMessages.dependencyFailedReason(failedDependency));
                    continue;
                }
                Placement placement = bestPlacement(occurrence);
                if (placement != null) {
                    place(occurrence, placement);
                } else if (!bumpLowerPriorities(occurrence)) {
                    fail(occurrence, ScheduleMessages.noSlotReason(occurrence, Placements.taskBreak(occurrence.task()),
                            occurrence.lastResortEnd(), notBefore));
                }
            }
            return build();
        }

        private Schedule build() {
            ScheduleBuilder schedule = new ScheduleBuilder(plan);
            placed.forEach((occurrence, task) -> {
                schedule.addTask(task.date(), occurrence, task.time(), task.breakAfter());
                LocalDateTime end = task.time().endOn(task.date());
                if (occurrence.deadlineSetBy() != null && end.isAfter(occurrence.preferredEnd())) {
                    schedule.addWarning(occurrence, task.date(), ScheduleMessages.closeToDeadlineWarning(plan, occurrence, end));
                }
            });
            unscheduled.forEach(task -> schedule.addUnscheduled(task.occurrence(), task.reason()));
            return schedule.build();
        }

        private void place(TaskOccurrence occurrence, Placement placement) {
            Duration breakAfter = Placements.breakAfter(occurrence.task(), plan);
            DayCalendar.Block block = new DayCalendar.Block(placement.time(), breakAfter, occurrence.task().taskBreak() == null);
            calendars.get(placement.date()).place(block);
            placed.put(occurrence, new Placed(placement.date(), placement.time(), breakAfter, block));
            endOf.put(occurrence.name(), placement.time().endOn(placement.date()));
        }

        private void remove(TaskOccurrence occurrence) {
            Placed task = placed.remove(occurrence);
            calendars.get(task.date()).remove(task.block());
            endOf.remove(occurrence.name());
        }

        private void fail(TaskOccurrence occurrence, String reason) {
            unscheduled.add(new Unscheduled(occurrence, reason));
            failed.add(occurrence.name());
        }

        // One pass, best slot per tier: 1. full breaks, before the buffer; 2. full breaks, before the deadline;
        // 3. global breaks cut. Candidates come in time order, so on a tie the earliest is kept.
        private Placement bestPlacement(TaskOccurrence occurrence) {
            Placement keepsBuffer = null;
            Placement keepsDeadline = null;
            Placement cutsBreaks = null;
            for (LocalDate date : datesFor(occurrence)) {
                DayCalendar calendar = calendars.get(date);
                for (int start : candidateStarts(calendar, occurrence)) {
                    Placement slot = slot(calendar, occurrence, date, start);
                    if (slot == null) {
                        continue;
                    }
                    LocalDateTime end = slot.time().endOn(date);
                    if (slot.cut().isZero() && endsBy(end, occurrence.preferredEnd())) {
                        keepsBuffer = slot.isBetterThan(keepsBuffer) ? slot : keepsBuffer;
                    } else if (slot.cut().isZero() && endsBy(end, occurrence.hardEnd())) {
                        keepsDeadline = slot.isBetterThan(keepsDeadline) ? slot : keepsDeadline;
                    } else {
                        cutsBreaks = slot.isBetterLastResortThan(cutsBreaks) ? slot : cutsBreaks;
                    }
                }
            }
            return keepsBuffer != null ? keepsBuffer : keepsDeadline != null ? keepsDeadline : cutsBreaks;
        }

        // Moves strictly lower-priority tasks out of the way, places the task, then places them again (they may
        // not bump anything themselves). Never moves a task something placed depends on, or its own dependency.
        private boolean bumpLowerPriorities(TaskOccurrence task) {
            Bump best = null;
            for (LocalDate date : datesFor(task)) {
                List<TaskOccurrence> bumpable = placed.entrySet().stream()
                        .filter(entry -> entry.getValue().date().equals(date) && mayBump(task, entry.getKey()))
                        .map(Map.Entry::getKey).sorted(BY_PRIORITY).toList();
                if (bumpable.isEmpty()) {
                    continue;
                }
                List<DayCalendar.Block> blocks = bumpable.stream().map(occurrence -> placed.get(occurrence).block()).toList();
                DayCalendar emptied = calendars.get(date).without(blocks);
                for (int start : candidateStarts(emptied, task)) {
                    if (slot(emptied, task, date, start) == null) {
                        continue;
                    }
                    // Put back every task that doesn't get in the way.
                    DayCalendar trial = calendars.get(date).without(blocks);
                    List<TaskOccurrence> blockers = new ArrayList<>();
                    for (TaskOccurrence other : bumpable) {
                        DayCalendar.Block block = placed.get(other).block();
                        trial.place(block);
                        if (slot(trial, task, date, start) == null) {
                            trial.remove(block);
                            blockers.add(other);
                        }
                    }
                    int highest = blockers.stream().mapToInt(blocker -> blocker.task().priority().ordinal()).min().orElse(-1);
                    Bump bump = new Bump(slot(trial, task, date, start), blockers, highest);
                    if (!blockers.isEmpty() && bump.isBetterThan(best)) {
                        best = bump;
                    }
                }
            }
            if (best == null) {
                return false;
            }
            best.blockers().forEach(this::remove);
            place(task, best.placement());
            for (TaskOccurrence blocker : best.blockers()) {
                Placement placement = bestPlacement(blocker);
                if (placement != null) {
                    place(blocker, placement);
                } else {
                    fail(blocker, ScheduleMessages.bumpedReason(task.name()));
                }
            }
            return true;
        }

        private boolean mayBump(TaskOccurrence task, TaskOccurrence other) {
            return other.task().priority().compareTo(task.task().priority()) > 0
                    && !task.task().dependencies().contains(other.name())
                    && placed.keySet().stream().noneMatch(p -> p.task().dependencies().contains(other.name()));
        }

        // null if the task can't start there: before its dependencies end, past its last-resort end, or not fitting.
        private Placement slot(DayCalendar calendar, TaskOccurrence occurrence, LocalDate date, int start) {
            int duration = (int) occurrence.task().duration().toSeconds();
            TimeRange time = TimeRange.ofSeconds(start, start + duration);
            LocalDateTime earliestStart = occurrence.task().dependencies().stream().map(endOf::get)
                    .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
            if (earliestStart != null && date.atTime(time.startTime()).isBefore(earliestStart)) {
                return null;
            }
            if (!endsBy(time.endOn(date), occurrence.lastResortEnd())) {
                return null;
            }
            Optional<Duration> cut = calendar.breakCut(time, Placements.taskBreak(occurrence.task()),
                    Placements.breakAfter(occurrence.task(), plan));
            return cut.map(c -> new Placement(date, time,
                    EnergyMatch.fit(plan, date.getDayOfWeek(), time, occurrence.task().effort()), c)).orElse(null);
        }

        private List<LocalDate> datesFor(TaskOccurrence occurrence) {
            return occurrence.date() != null ? List.of(occurrence.date()) : List.copyOf(calendars.keySet());
        }

        // Right after a block's break (full breaks) and right at its end (cut breaks) are both candidates.
        private Set<Integer> candidateStarts(DayCalendar calendar, TaskOccurrence occurrence) {
            int length = (int) occurrence.task().duration().plus(Placements.taskBreak(occurrence.task())).toSeconds();
            int step = (int) settings.startStep().toSeconds();
            Set<Integer> starts = new TreeSet<>(calendar.candidateStarts(length, step, false));
            starts.addAll(calendar.candidateStarts(length, step, true));
            return starts;
        }
    }

    private static final Comparator<TaskOccurrence> BY_PRIORITY = Comparator.comparing(o -> o.task().priority());

    private static boolean endsBy(LocalDateTime end, LocalDateTime limit) {
        return limit == null || !end.isAfter(limit);
    }
}
