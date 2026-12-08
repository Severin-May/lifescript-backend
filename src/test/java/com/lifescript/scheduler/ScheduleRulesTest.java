package com.lifescript.scheduler;

import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;
import org.junit.jupiter.api.Test;
import org.opentest4j.AssertionFailedError;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static com.lifescript.TestPlans.build;
import static org.junit.jupiter.api.Assertions.assertThrows;

// The checker must reject broken schedules, or passing it would prove nothing.
class ScheduleRulesTest {

    private static final LocalDate MON = LocalDate.parse("2026-10-05");
    private static final LocalDateTime NOW = MON.atStartOfDay();
    private static final Plan PLAN = build("""
            plan: p
            period: 2026-10-05 to 2026-10-05

            settings:
            break: 10m

            availability:
            monday: 09:00-12:00

            tasks:
            task: a
            duration: 1h
            priority: high
            effort: high

            task: b
            duration: 1h
            priority: high
            effort: high
            dependencies: a
            """);

    private static ScheduleEntry entry(EntryType type, String name, String start, String end) {
        return new ScheduleEntry(type, name, new TimeRange(LocalTime.parse(start), LocalTime.parse(end)), null);
    }

    private static Schedule monday(ScheduleEntry... entries) {
        return new Schedule(Map.of(MON, List.of(entries)), List.of(), List.of());
    }

    @Test
    void aCorrectSchedule_passes() {
        ScheduleRules.assertFollowsTheRules(PLAN, NOW, monday(
                entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:10"),
                entry(EntryType.TASK, "b", "10:10", "11:10"), entry(EntryType.BREAK, "b", "11:10", "11:20")));
    }

    @Test
    void brokenSchedules_areRejected() {
        // b too close to a (no 10m break)
        assertRejected(monday(entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:10"),
                entry(EntryType.TASK, "b", "10:00", "11:00"), entry(EntryType.BREAK, "b", "11:00", "11:10")));
        // outside the free time
        assertRejected(monday(entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:10"),
                entry(EntryType.TASK, "b", "11:30", "12:30"), entry(EntryType.BREAK, "b", "12:30", "12:40")));
        // b before its dependency a
        assertRejected(monday(entry(EntryType.TASK, "b", "09:00", "10:00"), entry(EntryType.BREAK, "b", "10:00", "10:10"),
                entry(EntryType.TASK, "a", "10:10", "11:10"), entry(EntryType.BREAK, "a", "11:10", "11:20")));
        // a break missing
        assertRejected(monday(entry(EntryType.TASK, "a", "09:00", "10:00"),
                entry(EntryType.TASK, "b", "10:10", "11:10"), entry(EntryType.BREAK, "b", "11:10", "11:20")));
        // b neither placed nor listed as unscheduled
        assertRejected(monday(entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:10")));
    }

    private static final Plan WITH_ROUTINE = build("""
            plan: p
            period: 2026-10-05 to 2026-10-05

            settings:
            break: 10m

            availability:
            monday: 09:00-12:00

            routines:
            routine: standup
            time: 10:00
            repeats: monday
            activities:
            talk: 30m

            tasks:
            task: a
            duration: 30m
            priority: high
            effort: high
            """);

    @Test
    void nextToARoutine_theTaskBeforeKeepsItsBreak_andTheRoutineKeepsTheGlobalBreakAfterIt() {
        ScheduleEntry standup = entry(EntryType.ROUTINE, "standup", "10:00", "10:30");

        ScheduleRules.assertFollowsTheRules(WITH_ROUTINE, NOW, monday(
                entry(EntryType.TASK, "a", "09:20", "09:50"), entry(EntryType.BREAK, "a", "09:50", "10:00"), standup));
        ScheduleRules.assertFollowsTheRules(WITH_ROUTINE, NOW, monday(
                standup, entry(EntryType.TASK, "a", "10:40", "11:10"), entry(EntryType.BREAK, "a", "11:10", "11:20")));

        assertRejected(WITH_ROUTINE, monday(
                entry(EntryType.TASK, "a", "09:25", "09:55"), entry(EntryType.BREAK, "a", "09:55", "10:05"), standup));
        assertRejected(WITH_ROUTINE, monday(
                standup, entry(EntryType.TASK, "a", "10:35", "11:05"), entry(EntryType.BREAK, "a", "11:05", "11:15")));
    }

    private static Schedule monday(List<ScheduleWarning> warnings, ScheduleEntry... entries) {
        return new Schedule(Map.of(MON, List.of(entries)), List.of(), warnings);
    }

    @Test
    void aShortGlobalBreak_passesOnlyWithItsWarning() {
        ScheduleEntry[] entries = {entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:05"),
                entry(EntryType.TASK, "b", "10:05", "11:05"), entry(EntryType.BREAK, "b", "11:05", "11:15")};

        ScheduleRules.assertFollowsTheRules(PLAN, NOW,
                monday(List.of(new ScheduleWarning("a", MON, "only 5m break after 'a'")), entries));
        assertRejected(monday(List.of(), entries));
    }

    @Test
    void aCutTaskBreak_isRejected_evenWithAWarning() {
        Plan plan = build("""
                plan: p
                period: 2026-10-05 to 2026-10-05

                availability:
                monday: 09:00-12:00

                tasks:
                task: a
                duration: 1h
                priority: high
                effort: high
                break: 30m

                task: b
                duration: 1h
                priority: high
                effort: high
                """);

        assertRejected(plan, monday(List.of(new ScheduleWarning("a", MON, "only 10m break after 'a'")),
                entry(EntryType.TASK, "a", "09:00", "10:00"), entry(EntryType.BREAK, "a", "10:00", "10:10"),
                entry(EntryType.TASK, "b", "10:10", "11:10")));
    }

    private static void assertRejected(Schedule schedule) {
        assertRejected(PLAN, schedule);
    }

    private static void assertRejected(Plan plan, Schedule schedule) {
        assertThrows(AssertionFailedError.class, () -> ScheduleRules.assertFollowsTheRules(plan, NOW, schedule));
    }
}
