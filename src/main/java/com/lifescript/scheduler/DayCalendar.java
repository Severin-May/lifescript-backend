package com.lifescript.scheduler;

import com.lifescript.model.FixedCommitment;
import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

// One day of a schedule being built: free time and what's already placed. Breaks only come after things.
public final class DayCalendar {

    // breakMayShrink: true for the global break, which may be cut as a last resort.
    public record Block(TimeRange time, Duration breakAfter, boolean breakMayShrink) {

        int start() {
            return time.startTime().toSecondOfDay();
        }

        int end() {
            return time.endSecondOfDay();
        }

        // A break ends at midnight.
        long freeFrom() {
            return Math.min(TimeRange.SECONDS_PER_DAY, end() + breakAfter.toSeconds());
        }

        long strictlyFreeFrom() {
            return breakMayShrink ? end() : freeFrom();
        }
    }

    private final List<TimeRange> free;
    private final List<Block> blocks = new ArrayList<>();

    public DayCalendar(List<TimeRange> free, List<Block> fixed) {
        this.free = List.copyOf(free);
        fixed.forEach(this::place);
    }

    // Every date of the period, with its routines and events placed.
    public static Map<LocalDate, DayCalendar> forPeriod(Plan plan, LocalDateTime notBefore) {
        Map<LocalDate, List<TimeRange>> free = AvailableTime.of(plan, notBefore);
        List<FixedCommitment> commitments = new ArrayList<>(plan.routines());
        commitments.addAll(plan.events());

        Map<LocalDate, DayCalendar> calendars = new TreeMap<>();
        for (Map.Entry<LocalDate, List<TimeRange>> day : free.entrySet()) {
            List<Block> fixed = commitments.stream().filter(commitment -> commitment.occursOn(day.getKey()))
                    .map(commitment -> new Block(commitment.timeRange(), plan.globalBreak(), true)).toList();
            calendars.put(day.getKey(), new DayCalendar(day.getValue(), fixed));
        }
        return calendars;
    }

    // Where a task of `length` seconds (work + task break) could start: the start of each opening, then every
    // step on the clock.
    public List<Integer> candidateStarts(int length, int step, boolean shrinkingBreaks) {
        return openings(shrinkingBreaks).stream()
                .flatMap(opening -> Placements.candidateStarts(opening, length, step).stream()).toList();
    }

    // shrinkingBreaks: global breaks don't cover free time.
    public List<TimeRange> openings(boolean shrinkingBreaks) {
        List<TimeRange> openings = free;
        for (Block block : blocks) {
            long until = shrinkingBreaks ? block.strictlyFreeFrom() : block.freeFrom();
            openings = AvailableTime.minus(openings, TimeRange.ofSeconds(block.start(), (int) until));
        }
        return openings.stream().sorted(Comparator.comparing(TimeRange::startTime)).toList();
    }

    public List<Integer> candidateStarts(int length, int step) {
        return candidateStarts(length, step, false);
    }

    // Whether a task may go at `time` with every break kept in full.
    public boolean fits(TimeRange time, Duration taskBreak, Duration breakAfter) {
        return breakCut(time, taskBreak, breakAfter).filter(Duration::isZero).isPresent();
    }

    // Global break cut by placing a task at `time`; empty if it can't go there even with cut breaks.
    // Only the nearest blocks count, so a global break may run into unavailable time.
    public Optional<Duration> breakCut(TimeRange time, Duration taskBreak, Duration breakAfter) {
        int start = time.startTime().toSecondOfDay();
        int end = time.endSecondOfDay();
        long endWithTaskBreak = end + taskBreak.toSeconds();
        boolean inFreeTime = free.stream().anyMatch(range ->
                range.startTime().toSecondOfDay() <= start && endWithTaskBreak <= range.endSecondOfDay());
        if (!inFreeTime) {
            return Optional.empty();
        }

        Block previous = null;
        Block next = null;
        for (Block block : blocks) {
            if (block.end() <= start) {
                previous = previous == null || block.end() > previous.end() ? block : previous;
            } else if (end <= block.start()) {
                next = next == null || block.start() < next.start() ? block : next;
            } else {
                return Optional.empty();
            }
        }

        long cut = 0;
        if (previous != null && start < previous.freeFrom()) {
            if (!previous.breakMayShrink()) {
                return Optional.empty();
            }
            cut += previous.freeFrom() - start;
        }
        if (next != null) {
            long gap = next.start() - end;
            if (gap < taskBreak.toSeconds()) {
                return Optional.empty();
            }
            cut += Math.max(0, breakAfter.toSeconds() - gap);
        }
        return Optional.of(Duration.ofSeconds(cut));
    }

    public void place(Block block) {
        blocks.add(block);
    }

    public void remove(Block block) {
        blocks.removeIf(placed -> placed == block);
    }

    // A copy without the given blocks.
    public DayCalendar without(Collection<Block> removed) {
        DayCalendar copy = new DayCalendar(free, List.of());
        blocks.stream().filter(block -> removed.stream().noneMatch(other -> other == block)).forEach(copy::place);
        return copy;
    }
}
