package com.lifescript.scheduler.csp;

import com.lifescript.model.Plan;
import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.EntryType;
import com.lifescript.scheduler.Schedule;
import com.lifescript.scheduler.ScheduleEntry;
import com.lifescript.scheduler.ScheduleRules;
import com.lifescript.scheduler.ScheduleWarning;
import com.lifescript.scheduler.SchedulerSettings;
import com.lifescript.scheduler.UnscheduledTask;
import com.lifescript.scheduler.greedy.GreedyScheduler;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static com.lifescript.TestPlans.build;
import static com.lifescript.TestPlans.load;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChocoSchedulerTest {

    private static final LocalDate MON = LocalDate.parse("2026-10-05");
    private static final LocalDateTime NOW = MON.atStartOfDay();

    private static Plan monday(String availability, String tasks) {
        return build("""
                plan: p
                period: 2026-10-05 to 2026-10-05

                availability:
                monday: %s

                tasks:
                %s
                """.formatted(availability, tasks));
    }

    private static List<String> taskNames(Schedule schedule) {
        return schedule.entriesOn(MON).stream().filter(e -> e.type() == EntryType.TASK).map(ScheduleEntry::name).toList();
    }

    private static ScheduleEntry task(String name, String start, String end) {
        return new ScheduleEntry(EntryType.TASK, name, new TimeRange(LocalTime.parse(start), LocalTime.parse(end)), null);
    }

    @Test
    void fullPlan_everyTaskIsPlaced_andProvenOptimal() throws IOException {
        Plan plan = build(load("fullPlan.ls"));
        ChocoScheduler choco = new ChocoScheduler();

        CspSolution solution = choco.solve(CspProblem.of(plan, NOW, SchedulerSettings.DEFAULTS));

        assertTrue(solution.optimal());
        assertEquals(List.of(), choco.schedule(plan, NOW).unscheduled());
    }

    @Test
    void onlyOneSlotForTheLongTask_bothPlaceBoth() {
        // b fits only at 09:00, so greedy treats it as tight and places it first.
        Plan plan = monday("09:00-11:00, 12:00-13:00", """
                task: a
                duration: 1h
                priority: high
                effort: moderate

                task: b
                duration: 2h
                priority: medium
                effort: moderate
                """);

        List<ScheduleEntry> bothPlaced = List.of(task("b", "09:00", "11:00"), task("a", "12:00", "13:00"));
        assertEquals(bothPlaced, new GreedyScheduler().schedule(plan, NOW).entriesOn(MON));
        assertEquals(bothPlaced, new ChocoScheduler().schedule(plan, NOW).entriesOn(MON));
    }

    private static Plan mondayWithEnergy(String availability, String energy, String tasks) {
        return build("""
                plan: p
                period: 2026-10-05 to 2026-10-05

                availability:
                monday: %s

                energy profile:
                default:
                %s

                tasks:
                %s
                """.formatted(availability, energy, tasks));
    }

    @Test
    void energy_isMatchedForAllTasksTogether() {
        // 'x' (moderate effort) is equally off at 09:00 (high) and 10:00 (low), so greedy takes the earlier one,
        // the only good hour for 'y' (high effort). Looking at both, 'y' gets the high hour.
        Plan plan = mondayWithEnergy("09:00-11:00", "09:00-10:00: high\n10:00-11:00: low", """
                task: x
                duration: 1h
                priority: critical
                effort: moderate

                task: y
                duration: 1h
                priority: high
                effort: high
                """);

        assertEquals(List.of(task("x", "09:00", "10:00"), task("y", "10:00", "11:00")),
                new GreedyScheduler().schedule(plan, NOW).entriesOn(MON));
        assertEquals(List.of(task("y", "09:00", "10:00"), task("x", "10:00", "11:00")),
                new ChocoScheduler().schedule(plan, NOW).entriesOn(MON));
    }

    @Test
    void endingBeforeTheDeadlineBuffer_beatsABetterEnergyMatch() {
        // The only high-energy hour ends at 16:00, inside the 2h buffer before the 17:00 deadline.
        Plan plan = mondayWithEnergy("09:00-17:00", "09:00-15:00: low\n15:00-16:00: high\n16:00-17:00: low", """
                task: focus
                duration: 1h
                priority: high
                effort: high
                deadline: 2026-10-05 17:00
                """);

        Schedule schedule = new ChocoScheduler().schedule(plan, NOW);

        assertEquals(List.of(task("focus", "09:00", "10:00")), schedule.entriesOn(MON));
        assertEquals(List.of(), schedule.warnings());
    }

    @Test
    void endingInsideTheBuffer_whenNothingElseFits_isWarned_likeGreedy() {
        Plan plan = monday("09:00-12:00", """
                task: report
                duration: 2h
                priority: high
                effort: moderate
                deadline: 2026-10-05 11:30
                """);

        Schedule choco = new ChocoScheduler().schedule(plan, NOW);

        assertEquals(List.of(task("report", "09:00", "11:00")), choco.entriesOn(MON));
        assertEquals(new GreedyScheduler().schedule(plan, NOW).warnings(), choco.warnings());
        assertEquals("ends at 11:00, only 30m before its deadline at 11:30", choco.warnings().get(0).message());
    }

    @Test
    void strictPriorities_oneCriticalTaskBeatsTwoHighOnes() {
        Plan plan = monday("09:00-11:00", """
                task: big
                duration: 2h
                priority: critical
                effort: low

                task: small_1
                duration: 1h
                priority: high
                effort: low

                task: small_2
                duration: 1h
                priority: high
                effort: low
                """);

        Schedule schedule = new ChocoScheduler().schedule(plan, NOW);

        assertEquals(List.of("big"), taskNames(schedule));
        assertEquals(List.of(
                        new UnscheduledTask("small_1", null, "didn't fit together with the other tasks", null),
                        new UnscheduledTask("small_2", null, "didn't fit together with the other tasks", null)),
                schedule.unscheduled());
    }

    @Test
    void unscheduledTasks_sayWhy_likeTheGreedyScheduler() {
        Plan plan = monday("09:00-11:00", """
                task: huge
                duration: 3h
                priority: high
                effort: low

                task: after_huge
                duration: 1h
                priority: high
                effort: low
                dependencies: huge
                """);

        assertEquals(List.of(
                        new UnscheduledTask("huge", null, "no free slot long enough in the period", null),
                        new UnscheduledTask("after_huge", null, "depends on 'huge', which couldn't be scheduled", null)),
                new ChocoScheduler().schedule(plan, NOW).unscheduled());
    }

    private static Plan mondayWithStandupAt11(String availability, String taskBreak) {
        return build("""
                plan: p
                period: 2026-10-05 to 2026-10-05

                settings:
                break: 10m

                availability:
                monday: %s

                routines:
                routine: standup
                time: 11:00
                repeats: monday
                activities:
                talk: 30m

                tasks:
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                break: %s
                """.formatted(availability, taskBreak));
    }

    private static ScheduleEntry entry(EntryType type, String name, String start, String end) {
        return new ScheduleEntry(type, name, new TimeRange(LocalTime.parse(start), LocalTime.parse(end)), null);
    }

    @Test
    void beforeARoutine_onlyTheTasksOwnBreakIsKept_likeGreedy() {
        Schedule choco = new ChocoScheduler().schedule(mondayWithStandupAt11("09:30-12:00", "30m"), NOW);

        assertEquals(List.of(entry(EntryType.TASK, "deep_work", "09:30", "10:30"),
                entry(EntryType.BREAK, "deep_work", "10:30", "11:00"),
                entry(EntryType.ROUTINE, "standup", "11:00", "11:30")), choco.entriesOn(MON));
    }

    @Test
    void taskBreakOfZero_mayRunRightUpToARoutine_likeGreedy() {
        Schedule choco = new ChocoScheduler().schedule(mondayWithStandupAt11("10:00-12:00", "0m"), NOW);

        assertEquals(List.of(entry(EntryType.TASK, "deep_work", "10:00", "11:00"),
                entry(EntryType.ROUTINE, "standup", "11:00", "11:30")), choco.entriesOn(MON));
    }

    @Test
    void theBreakAfterATask_endsAtMidnight_soTheNextDayStartsFree() {
        // Each day has room for one 1h task. a's 30m break would run to 00:30 if it carried over to tuesday.
        Plan plan = build("""
                plan: p
                period: 2026-10-05 to 2026-10-06

                settings:
                break: 30m

                availability:
                monday: 23:00-00:00
                tuesday: 00:00-01:00

                tasks:
                task: a
                duration: 1h
                priority: high
                effort: moderate

                task: b
                duration: 1h
                priority: high
                effort: moderate
                """);

        Schedule choco = new ChocoScheduler().schedule(plan, NOW);

        assertEquals(List.of(), choco.unscheduled());
        ScheduleRules.assertFollowsTheRules(plan, NOW, choco);
        assertEquals(1, taskNames(choco).size());
        assertEquals(1, choco.entriesOn(MON.plusDays(1)).stream().filter(e -> e.type() == EntryType.TASK).count());
    }
    private static Plan monday(String availability, String settings, String extra, String tasks) {
        return build("""
                plan: p
                period: 2026-10-05 to 2026-10-05

                %s

                availability:
                monday: %s

                %s

                tasks:
                %s
                """.formatted(settings.isEmpty() ? "" : "settings:\n" + settings, availability, extra, tasks));
    }

    private static String routineAt(String name, String time) {
        return "routines:\nroutine: %s\ntime: %s\nrepeats: monday\nactivities:\nactivity: 30m\n".formatted(name, time);
    }

    private static String oneHourTask(String name, String priority, String extra) {
        return "task: %s\nduration: 1h\npriority: %s\neffort: moderate\n%s\n".formatted(name, priority, extra);
    }

    @Test
    void aBreakIsNotCut_whileAnySlotKeepsIt_evenWithWorseEnergy() {
        Schedule choco = new ChocoScheduler().schedule(monday("09:00-12:00", "break: 30m", routineAt("warmup", "09:00")
                + "energy profile:\ndefault:\n09:30-10:30: high\n10:30-12:00: low\n",
                "task: deep_work\nduration: 1h\npriority: high\neffort: high\n"), NOW);

        assertEquals(entry(EntryType.TASK, "deep_work", "10:00", "11:00"), choco.entriesOn(MON).get(1));
        assertEquals(List.of(), choco.warnings());
    }

    @Test
    void lastResort_theSmallestCut() {
        Schedule choco = new ChocoScheduler().schedule(monday("08:55-10:00", "break: 10m", routineAt("standup", "10:00"),
                oneHourTask("deep_work", "high", "")), NOW);

        assertEquals(entry(EntryType.TASK, "deep_work", "08:55", "09:55"), choco.entriesOn(MON).get(0));
        assertEquals(List.of(new ScheduleWarning("deep_work", MON, "only 5m break after 'deep_work'")), choco.warnings());
    }

    @Test
    void lastResort_aRoutinesBreakMayBeCut() {
        Schedule choco = new ChocoScheduler().schedule(monday("10:30-11:30", "break: 10m", routineAt("standup", "10:00"),
                oneHourTask("deep_work", "high", "")), NOW);

        assertEquals(entry(EntryType.TASK, "deep_work", "10:30", "11:30"), choco.entriesOn(MON).get(1));
        assertEquals(List.of(new ScheduleWarning("standup", MON, "no break after 'standup'")), choco.warnings());
    }

    @Test
    void lastResort_cutsTheGlobalBreak_butNeverATaskBreak() {
        Plan global = monday("09:00-11:00", "break: 30m", "", oneHourTask("first", "high", "") + oneHourTask("second", "low", ""));
        Schedule withGlobal = new ChocoScheduler().schedule(global, NOW);
        assertEquals(List.of(), withGlobal.unscheduled());
        assertEquals(1, withGlobal.warnings().size());
        ScheduleRules.assertFollowsTheRules(global, NOW, withGlobal);

        Schedule withTaskBreak = new ChocoScheduler().schedule(
                monday("09:00-11:00", "", "", oneHourTask("first", "high", "break: 30m") + oneHourTask("second", "low", "")), NOW);
        assertEquals(List.of("second"), withTaskBreak.unscheduled().stream().map(UnscheduledTask::name).toList());
    }

    @Test
    void lastResort_aDependencysBreakMayBeCut_soItsDependentMeetsItsDeadline() {
        Schedule choco = new ChocoScheduler().schedule(monday("15:00-17:00", "break: 10m", "",
                oneHourTask("prep", "high", "") + oneHourTask("report", "high", "deadline: 2026-10-05 17:00\ndependencies: prep")), NOW);

        assertEquals(List.of(), choco.unscheduled());
        assertTrue(choco.warnings().contains(new ScheduleWarning("prep", MON, "no break after 'prep'")),
                () -> "Got: " + choco.warnings());
    }
}
