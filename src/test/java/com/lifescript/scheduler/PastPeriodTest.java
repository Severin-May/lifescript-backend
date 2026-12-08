package com.lifescript.scheduler;

import com.lifescript.model.Plan;
import com.lifescript.scheduler.csp.ChocoScheduler;
import com.lifescript.scheduler.greedy.GreedyScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Stream;

import static com.lifescript.TestPlans.build;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

// A period that started before today (TestPlans.TODAY, Monday 2024-01-01): tasks only from now on.
class PastPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2024, 1, 1);
    private static final LocalDateTime NOW = TODAY.atTime(10, 7);

    private static final Plan PLAN = build("""
            plan: p
            period: 2023-12-29 to 2024-01-04

            availability:
                friday: 09:00-17:00
                saturday: 09:00-17:00
                monday: 09:00-17:00
                tuesday: 09:00-17:00

            routines:
                routine: walk
                    time: 08:00
                    repeats: daily
                    activities:
                        walk: 30m

            events:
                event: call
                    date: 2023-12-29
                    time: 10:00-11:00

            tasks:
                task: review
                    duration: 30m
                    priority: low
                    effort: low
                    repeats: friday, monday, tuesday

                task: overdue
                    duration: 1h
                    priority: high
                    effort: high
                    deadline: 2023-12-30 12:00

                task: prep
                    duration: 1h
                    priority: medium
                    effort: moderate

                task: report
                    duration: 1h
                    priority: high
                    effort: high
                    deadline: 2024-01-01 09:30
                    dependencies: prep
            """);

    static Stream<Arguments> schedulers() {
        return Stream.of(
                Arguments.of("greedy", new GreedyScheduler()),
                Arguments.of("choco", new ChocoScheduler(SchedulerSettings.DEFAULTS, Duration.ofMillis(500))));
    }

    private static String reasonFor(Schedule schedule, String name) {
        return schedule.unscheduled().stream().filter(u -> u.name().equals(name)).findFirst().orElseThrow().reason();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schedulers")
    void tasksGoOnlyFromNowOn_routinesAndEventsStayOnPastDays(String name, Scheduler scheduler) {
        Schedule schedule = scheduler.schedule(PLAN, NOW);

        ScheduleRules.assertFollowsTheRules(PLAN, NOW, schedule);
        schedule.days().forEach((date, entries) -> entries.stream()
                .filter(entry -> entry.type() == EntryType.TASK)
                .forEach(task -> assertFalse(date.atTime(task.timeRange().startTime()).isBefore(NOW),
                        () -> task.name() + " placed in the past on " + date)));
        LocalDate friday = LocalDate.of(2023, 12, 29);
        assertEquals(List.of("walk", "call"), schedule.entriesOn(friday).stream().map(ScheduleEntry::name).toList());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schedulers")
    void repeatingCopiesOnPastDays_areSkipped_notUnscheduled(String name, Scheduler scheduler) {
        Schedule schedule = scheduler.schedule(PLAN, NOW);

        assertTrue(schedule.unscheduled().stream().noneMatch(u -> u.date() != null && u.date().isBefore(TODAY)),
                () -> "unscheduled copies on past days: " + schedule.unscheduled());
        List<LocalDate> reviewDays = schedule.days().entrySet().stream()
                .filter(day -> day.getValue().stream().anyMatch(e -> e.type() == EntryType.TASK && e.name().equals("review")))
                .map(day -> day.getKey()).toList();
        assertEquals(List.of(TODAY, TODAY.plusDays(1)), reviewDays);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schedulers")
    void aPassedDeadline_saysSo(String name, Scheduler scheduler) {
        Schedule schedule = scheduler.schedule(PLAN, NOW);

        assertEquals("its deadline (2023-12-30 12:00) has already passed", reasonFor(schedule, "overdue"));
        assertEquals("it had to end by 2024-01-01 08:30 so that 'report' (which depends on it) could meet its deadline,"
                + " and that time has passed", reasonFor(schedule, "prep"));
        assertEquals("depends on 'prep', which couldn't be scheduled", reasonFor(schedule, "report"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("schedulers")
    void todaysTasks_startAfterNow_roundedUpToTheStep(String name, Scheduler scheduler) {
        Schedule schedule = scheduler.schedule(PLAN, NOW);

        schedule.entriesOn(TODAY).stream().filter(entry -> entry.type() == EntryType.TASK)
                .forEach(task -> assertFalse(task.timeRange().startTime().isBefore(LocalTime.of(10, 15)), task::toString));
    }
}
