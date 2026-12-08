package com.lifescript.scheduler;

import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static com.lifescript.TestPlans.build;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ScheduleBuilderTest {

    private static final LocalDate MON = LocalDate.parse("2026-10-05");
    private static final Duration TEN = Duration.ofMinutes(10);

    // standup 10:00-10:30, then lunch 12:00-12:30 and walk 12:35-13:05 only 5 minutes apart.
    private static final Plan PLAN = build("""
            plan: p
            period: 2026-10-05 to 2026-10-05

            settings:
            break: 10m

            availability:
            monday: 08:00-14:00

            routines:
            routine: standup
            time: 10:00
            repeats: monday
            activities:
            talk: 30m

            routine: lunch
            time: 12:00
            repeats: monday
            activities:
            eat: 30m

            routine: walk
            time: 12:35
            repeats: monday
            activities:
            walk: 30m

            tasks:
            task: a
            duration: 1h
            priority: high
            effort: high
            """);

    private static final TaskOccurrence A = TaskOccurrences.of(PLAN, SchedulerSettings.DEFAULTS, MON.atStartOfDay()).get(0);

    private static TimeRange range(String start, String end) {
        return new TimeRange(LocalTime.parse(start), LocalTime.parse(end));
    }

    private static Schedule withA(String start, String end) {
        ScheduleBuilder builder = new ScheduleBuilder(PLAN);
        builder.addTask(MON, A, range(start, end), TEN);
        return builder.build();
    }

    private static ScheduleEntry breakOfA(String start, String end) {
        return new ScheduleEntry(EntryType.BREAK, "a", range(start, end), null);
    }

    @Test
    void aFullBreak_noWarning_evenWithRoutinesSideBySide() {
        Schedule schedule = withA("10:40", "11:40");

        assertEquals(breakOfA("11:40", "11:50"), schedule.entriesOn(MON).get(2));
        assertEquals(List.of(), schedule.warnings());
    }

    @Test
    void aTaskCloseAfterARoutine_cutsTheRoutinesBreak() {
        Schedule schedule = withA("10:35", "11:35");

        assertEquals(List.of(new ScheduleWarning("standup", MON, "only 5m break after 'standup'")), schedule.warnings());
        assertEquals(breakOfA("11:35", "11:45"), schedule.entriesOn(MON).get(2));
    }

    @Test
    void aTaskRightAfterARoutine_leavesItNoBreak() {
        assertEquals(List.of(new ScheduleWarning("standup", MON, "no break after 'standup'")),
                withA("10:30", "11:30").warnings());
    }

    @Test
    void aTasksOwnBreak_endsWhereTheNextEntryStarts() {
        Schedule schedule = withA("08:55", "09:55");

        assertEquals(breakOfA("09:55", "10:00"), schedule.entriesOn(MON).get(1));
        assertEquals(List.of(new ScheduleWarning("a", MON, "only 5m break after 'a'")), schedule.warnings());
    }
}
