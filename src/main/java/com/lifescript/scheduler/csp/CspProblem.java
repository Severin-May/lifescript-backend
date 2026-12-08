package com.lifescript.scheduler.csp;

import com.lifescript.model.Plan;
import com.lifescript.model.Priority;
import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.DayCalendar;
import com.lifescript.scheduler.EnergyFitScore;
import com.lifescript.scheduler.EnergyMatch;
import com.lifescript.scheduler.Placements;
import com.lifescript.scheduler.SchedulerSettings;
import com.lifescript.scheduler.TaskOccurrence;
import com.lifescript.scheduler.TaskOccurrences;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

// The scheduling problem as any CSP solver needs it, built once from a plan. Times are minutes from the
// start of the period's first day, so a start of 1500 is 01:00 on the second day.
// notBefore: "now" rounded up to the start step; nothing is placed earlier.
public record CspProblem(Plan plan, LocalDate firstDay, LocalDateTime notBefore, List<Item> items) {

    public static final int MINUTES_PER_DAY = 24 * 60;

    // starts: every allowed start, ascending; empty if the task can't go anywhere. For starts[k]: costs[k], how good
    // it is (lower is better, see cost); cutBefore[k], minutes it cuts of a routine's/event's break before it;
    // maxKept[k], most of its own break it can keep before the next routine/event or midnight. breakAfter: minutes
    // kept free after the task; a task break (taskBreak > 0) is never cut. dependencies: items that must end first.
    public record Item(TaskOccurrence occurrence, int[] starts, int[] costs, int[] cutBefore, int[] maxKept,
                       int duration, int breakAfter, int taskBreak, long weight, List<Integer> dependencies) {
    }

    private record Candidate(int start, int cost, int cutBefore, int maxKept) {
    }

    public CspProblem {
        items = List.copyOf(items);
    }

    public static CspProblem of(Plan plan, LocalDateTime now, SchedulerSettings settings) {
        LocalDate firstDay = plan.period().start();
        LocalDateTime notBefore = Placements.roundUpToStep(now, settings.startStep());
        // Only routines and events: the solver keeps tasks apart itself.
        Map<LocalDate, DayCalendar> calendars = DayCalendar.forPeriod(plan, notBefore);
        List<TaskOccurrence> occurrences = TaskOccurrences.of(plan, settings, notBefore);
        Map<Priority, Long> weights = strictWeights(occurrences);

        // Only one-off tasks can be dependencies, so a name is enough to find one.
        Map<String, Integer> oneOffIndex = new HashMap<>();
        for (int i = 0; i < occurrences.size(); i++) {
            if (occurrences.get(i).date() == null) {
                oneOffIndex.put(occurrences.get(i).name(), i);
            }
        }

        List<Item> items = new ArrayList<>();
        for (TaskOccurrence occurrence : occurrences) {
            List<Candidate> candidates = new ArrayList<>();
            for (Map.Entry<LocalDate, DayCalendar> day : calendars.entrySet()) {
                if (occurrence.date() == null || occurrence.date().equals(day.getKey())) {
                    candidates.addAll(candidates(plan, occurrence, day.getKey(), day.getValue(), firstDay, settings));
                }
            }
            items.add(item(plan, occurrence, candidates, weights.get(occurrence.task().priority()),
                    occurrence.task().dependencies().stream().map(oneOffIndex::get).toList()));
        }
        return new CspProblem(plan, firstDay, notBefore, items);
    }

    private static Item item(Plan plan, TaskOccurrence occurrence, List<Candidate> candidates, long weight,
                             List<Integer> dependencies) {
        return new Item(occurrence, candidates.stream().mapToInt(Candidate::start).toArray(),
                candidates.stream().mapToInt(Candidate::cost).toArray(),
                candidates.stream().mapToInt(Candidate::cutBefore).toArray(),
                candidates.stream().mapToInt(Candidate::maxKept).toArray(),
                (int) occurrence.task().duration().toMinutes(),
                (int) Placements.breakAfter(occurrence.task(), plan).toMinutes(),
                (int) Placements.taskBreak(occurrence.task()).toMinutes(), weight, dependencies);
    }

    public LocalDate dateOf(int minute) {
        return firstDay.plusDays(minute / MINUTES_PER_DAY);
    }

    public TimeRange timeOf(int start, int duration) {
        int minuteOfDay = start % MINUTES_PER_DAY;
        return TimeRange.ofSeconds(minuteOfDay * 60, (minuteOfDay + duration) * 60);
    }

    // The same problem with more allowed starts, e.g. where another scheduler placed the tasks: greedy also
    // starts a task right after the previous one and its break, which is often off the quarter-hour grid.
    // extraStarts[i]: a start for item i, or CspSolution.NOT_PLACED for none.
    public CspProblem withExtraStarts(int[] extraStarts) {
        Map<LocalDate, DayCalendar> calendars = DayCalendar.forPeriod(plan, notBefore);
        List<Item> extended = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            int extra = extraStarts[i];
            Candidate added = extra == CspSolution.NOT_PLACED || Arrays.stream(item.starts()).anyMatch(s -> s == extra)
                    ? null : candidate(plan, item.occurrence(), dateOf(extra), calendars.get(dateOf(extra)), extra % MINUTES_PER_DAY * 60, firstDay);
            if (added == null) {
                extended.add(item);
                continue;
            }
            List<Candidate> candidates = new ArrayList<>();
            for (int k = 0; k < item.starts().length; k++) {
                candidates.add(new Candidate(item.starts()[k], item.costs()[k], item.cutBefore()[k], item.maxKept()[k]));
            }
            candidates.add(added);
            candidates.sort(Comparator.comparingInt(Candidate::start));
            extended.add(item(plan, item.occurrence(), candidates, item.weight(), item.dependencies()));
        }
        return new CspProblem(plan, firstDay, notBefore, extended);
    }

    // The same candidates as the greedy scheduler, against routines and events: starts that keep every break and
    // starts that cut a global break, ending by the last-resort end.
    private static List<Candidate> candidates(Plan plan, TaskOccurrence occurrence, LocalDate date, DayCalendar calendar,
                                              LocalDate firstDay, SchedulerSettings settings) {
        int length = (int) occurrence.task().duration().plus(Placements.taskBreak(occurrence.task())).toSeconds();
        int step = (int) settings.startStep().toSeconds();
        Set<Integer> starts = new TreeSet<>(calendar.candidateStarts(length, step, false));
        starts.addAll(calendar.candidateStarts(length, step, true));
        List<Candidate> candidates = new ArrayList<>();
        for (int startSecond : starts) {
            Candidate candidate = candidate(plan, occurrence, date, calendar, startSecond, firstDay);
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        return candidates;
    }

    // null if the task can't start there.
    private static Candidate candidate(Plan plan, TaskOccurrence occurrence, LocalDate date, DayCalendar calendar,
                                       int startSecond, LocalDate firstDay) {
        Duration taskBreak = Placements.taskBreak(occurrence.task());
        Duration breakAfter = Placements.breakAfter(occurrence.task(), plan);
        TimeRange time = TimeRange.ofSeconds(startSecond, startSecond + (int) occurrence.task().duration().toSeconds());
        LocalDateTime end = time.endOn(date);
        if (occurrence.lastResortEnd() != null && end.isAfter(occurrence.lastResortEnd())) {
            return null;
        }
        Optional<Duration> cutBefore = calendar.breakCut(time, taskBreak, Duration.ZERO);
        Optional<Duration> cut = calendar.breakCut(time, taskBreak, breakAfter);
        if (cutBefore.isEmpty() || cut.isEmpty()) {
            return null;
        }
        long untilMidnight = (TimeRange.SECONDS_PER_DAY - time.endSecondOfDay()) / 60;
        int maxKept = (int) Math.min(untilMidnight, breakAfter.minus(cut.get().minus(cutBefore.get())).toMinutes());
        int start = (int) (date.toEpochDay() - firstDay.toEpochDay()) * MINUTES_PER_DAY + startSecond / 60;
        return new Candidate(start, cost(plan, occurrence, date, time, end, start), (int) cutBefore.get().toMinutes(), maxKept);
    }

    // In this order of importance, as the greedy scheduler decides: ending before the deadline buffer, then the
    // energy level matching the effort, then more time at exactly that level, then earlier. Each part stays below
    // one step of the part before it (distance 0-2 < 3, at most 96 quarters a day < 97, at most 168 hours in a
    // 7-day period < 169), so for one task a better part always wins.
    static int cost(Plan plan, TaskOccurrence occurrence, LocalDate date, TimeRange time, LocalDateTime end, int start) {
        int pastBuffer = occurrence.preferredEnd() != null && end.isAfter(occurrence.preferredEnd()) ? 1 : 0;
        EnergyFitScore fit = EnergyMatch.fit(plan, date.getDayOfWeek(), time, occurrence.task().effort());
        int quartersNotMatching = (int) Math.ceil((time.duration().toSeconds() - fit.matchingSeconds()) / 900.0);
        int hoursFromStart = start / 60;
        return ((pastBuffer * 3 + fit.distance()) * 97 + quartersNotMatching) * 169 + hoursFromStart;
    }

    // Strict: one task of a priority is worth more than all tasks of the lower priorities together.
    private static Map<Priority, Long> strictWeights(List<TaskOccurrence> occurrences) {
        Map<Priority, Long> weights = new EnumMap<>(Priority.class);
        long lowerTotal = 0;
        // Priority is declared CRITICAL, HIGH, MEDIUM, LOW, so walk it backwards.
        Priority[] priorities = Priority.values();
        for (int i = priorities.length - 1; i >= 0; i--) {
            Priority priority = priorities[i];
            long weight = lowerTotal + 1;
            weights.put(priority, weight);
            long count = occurrences.stream().filter(o -> o.task().priority() == priority).count();
            lowerTotal = Math.addExact(lowerTotal, Math.multiplyExact(count, weight));
        }
        return weights;
    }
}
