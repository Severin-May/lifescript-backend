package com.lifescript.scheduler.greedy;

import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.DayCalendar;
import com.lifescript.scheduler.SchedulerSettings;
import com.lifescript.scheduler.TaskOccurrence;
import com.lifescript.scheduler.TaskOccurrences;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.lifescript.TestPlans.build;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TaskPickerTest {

    private static final LocalDate MON = LocalDate.parse("2026-10-05");

    private static Plan plan(String availability, String tasks) {
        return build("""
                plan: p
                period: 2026-10-05 to 2026-10-11

                availability:
                %s

                tasks:
                %s
                """.formatted(availability, tasks));
    }

    private static String task(String name, String duration, String priority, String extra) {
        return "task: %s\nduration: %s\npriority: %s\neffort: moderate\n%s\n".formatted(name, duration, priority, extra);
    }

    // Picks without placing anything.
    private static List<String> order(Plan plan) {
        Map<LocalDate, DayCalendar> calendars = DayCalendar.forPeriod(plan, MON.atStartOfDay());
        TaskPicker picker = new TaskPicker(TaskOccurrences.of(plan, SchedulerSettings.DEFAULTS, MON.atStartOfDay()));
        List<String> order = new ArrayList<>();
        while (picker.hasNext()) {
            TaskOccurrence next = picker.next(calendars, Map.of());
            order.add(next.date() == null ? next.name() : next.name() + "@" + next.date().getDayOfWeek());
        }
        return order;
    }

    @Test
    void priorityBeatsADeadlineWithRoomToSpare() {
        assertEquals(List.of("important", "due_tuesday"), order(plan("monday: 09:00-17:00\ntuesday: 09:00-17:00",
                task("due_tuesday", "1h", "low", "deadline: 2026-10-06 17:00") + task("important", "1h", "critical", ""))));
    }

    @Test
    void aTightTaskGoesFirst() {
        // 2h free before its deadline: slack 1h < 1.5h.
        assertEquals(List.of("urgent", "important"), order(plan("monday: 09:00-11:00\ntuesday: 09:00-17:00",
                task("important", "1h", "critical", "") + task("urgent", "1h", "low", "deadline: 2026-10-05 11:00"))));
    }

    @Test
    void aRepeatingCopy_isTightOnlyWhenItsDayIsNearlyFull() {
        assertEquals(List.of("habit@MONDAY", "important", "habit@TUESDAY"), order(plan("monday: 09:00-10:00\ntuesday: 09:00-17:00",
                task("important", "1h", "critical", "") + task("habit", "30m", "low", "repeats: monday, tuesday"))));
    }

    @Test
    void neverBeforeItsDependencies() {
        assertEquals(List.of("a", "b"), order(plan("monday: 09:00-17:00",
                task("b", "1h", "critical", "dependencies: a") + task("a", "1h", "low", ""))));
    }

    @Test
    void aTaskBecomesTight_onceOthersTakeItsFreeTime() {
        Plan plan = plan("monday: 09:00-12:00", task("big", "1h", "critical", "") + task("other", "1h", "medium", "")
                + task("due", "1h", "low", "deadline: 2026-10-05 12:00"));
        Map<LocalDate, DayCalendar> calendars = DayCalendar.forPeriod(plan, MON.atStartOfDay());
        TaskPicker picker = new TaskPicker(TaskOccurrences.of(plan, SchedulerSettings.DEFAULTS, MON.atStartOfDay()));
        Map<String, LocalDateTime> endOf = new HashMap<>();

        assertEquals("big", picker.next(calendars, endOf).name());
        TimeRange placed = new TimeRange(LocalTime.of(9, 0), LocalTime.of(10, 0));
        calendars.get(MON).place(new DayCalendar.Block(placed, Duration.ZERO, true));
        endOf.put("big", MON.atTime(10, 0));

        // 2h left before its deadline: now tight, ahead of the higher-priority 'other'.
        assertEquals("due", picker.next(calendars, endOf).name());
        assertEquals("other", picker.next(calendars, endOf).name());
    }
}
