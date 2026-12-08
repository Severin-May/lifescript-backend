package com.lifescript.scheduler.greedy;

import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.EntryType;
import com.lifescript.scheduler.Schedule;
import com.lifescript.scheduler.ScheduleEntry;
import com.lifescript.scheduler.ScheduleWarning;
import com.lifescript.scheduler.UnscheduledTask;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static com.lifescript.TestPlans.build;
import static com.lifescript.TestPlans.load;
import static com.lifescript.scheduler.EntryType.BREAK;
import static com.lifescript.scheduler.EntryType.EVENT;
import static com.lifescript.scheduler.EntryType.ROUTINE;
import static com.lifescript.scheduler.EntryType.TASK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GreedySchedulerTest {

    private static final LocalDate MON = LocalDate.parse("2026-10-05");
    private static final String BREAK_10M = "settings:\nbreak: 10m\n";

    private static Schedule schedule(String source) {
        return schedule(source, MON.atStartOfDay());
    }

    private static Schedule schedule(String source, LocalDateTime now) {
        return new GreedyScheduler().schedule(build(source), now);
    }

    private static ScheduleEntry entry(EntryType type, String name, String start, String end) {
        return entry(type, name, start, end, null);
    }

    private static ScheduleEntry entry(EntryType type, String name, String start, String end, String note) {
        return new ScheduleEntry(type, name, new TimeRange(LocalTime.parse(start), LocalTime.parse(end)), note);
    }

    // 2026-10-05 is a Monday. No energy profile unless `extra` adds one, so all energy is moderate.
    private static String plan(String availability, String extra, String tasks) {
        return """
                plan: p
                period: 2026-10-05 to 2026-10-11

                availability:
                %s

                %s

                tasks:
                %s
                """.formatted(availability, extra, tasks);
    }

    @Test
    void fullPlan_everyTaskPlaced_byEnergyThenEarliest_withBreaks() throws IOException {
        // mon morning: research (2h) plus its 10m break doesn't fit before team_sync at 10:00,
        // so it goes to tue 09:00-11:00; write_report must follow it: wed 08:00-09:30.
        // inbox_zero (low effort) takes its day's first low-energy slot, else the first moderate one.
        Schedule schedule = new GreedyScheduler().schedule(build(load("fullPlan.ls")), LocalDateTime.parse("2026-10-05T00:00"));

        assertEquals(List.of(
                entry(ROUTINE, "morning_routine", "07:00", "07:35"),
                entry(ROUTINE, "team_sync", "10:00", "10:30"),
                entry(TASK, "inbox_zero", "18:00", "18:20"),
                entry(BREAK, "inbox_zero", "18:20", "18:30"),
                entry(ROUTINE, "evening_walk", "19:00", "19:45")), schedule.entriesOn(MON));

        // tue: available 09-12 (high), 14-18 (moderate); inbox_zero has no low energy, so the first moderate slot
        assertEquals(List.of(
                entry(ROUTINE, "morning_routine", "07:00", "07:35"),
                entry(TASK, "research", "09:00", "11:00"),
                entry(BREAK, "research", "11:00", "11:10"),
                entry(TASK, "inbox_zero", "14:00", "14:20"),
                entry(BREAK, "inbox_zero", "14:20", "14:30"),
                entry(ROUTINE, "evening_walk", "19:00", "19:45")), schedule.entriesOn(MON.plusDays(1)));
        assertEquals(List.of(
                entry(ROUTINE, "morning_routine", "07:00", "07:35"),
                entry(TASK, "write_report", "08:00", "09:30", "final draft for review"),
                entry(BREAK, "write_report", "09:30", "09:45"),
                entry(ROUTINE, "team_sync", "10:00", "10:30"),
                entry(EVENT, "dentist", "14:00", "15:00", "bring insurance card"),
                entry(TASK, "inbox_zero", "18:00", "18:20"),
                entry(BREAK, "inbox_zero", "18:20", "18:30"),
                entry(ROUTINE, "evening_walk", "19:00", "19:45")), schedule.entriesOn(MON.plusDays(2)));
        // thu: only the afternoon (moderate)
        assertTrue(schedule.entriesOn(MON.plusDays(3)).contains(entry(TASK, "inbox_zero", "13:00", "13:20")));
        // fri: available 09-13 (team_offsite after); 12-13 is uncovered (moderate), which beats high for a low-effort task
        assertTrue(schedule.entriesOn(MON.plusDays(4)).contains(entry(TASK, "inbox_zero", "12:00", "12:20")));
        // sat/sun: only the daily routine
        assertEquals(List.of(entry(ROUTINE, "morning_routine", "07:00", "07:35")), schedule.entriesOn(MON.plusDays(5)));

        assertEquals(List.of(), schedule.unscheduled());
        assertEquals(List.of(), schedule.warnings());
    }

    @Test
    void deadlineBufferIsSoft_taskEndingCloseToDeadline_isPlacedWithWarning() {
        // Due mon 11:00, so preferably done by 09:00, but availability only starts at 09:00.
        Schedule schedule = schedule(plan("monday: 09:00-12:00", "", """
                task: submit_form
                duration: 1h
                priority: high
                effort: moderate
                deadline: 2026-10-05 11:00
                """));

        assertEquals(List.of(entry(TASK, "submit_form", "09:00", "10:00")), schedule.entriesOn(MON));
        assertEquals(List.of(new ScheduleWarning("submit_form", MON, "ends at 10:00, only 1h before its deadline at 11:00")),
                schedule.warnings());
    }

    @Test
    void taskEndingExactlyAtItsDeadline_saysSo() {
        Schedule schedule = schedule(plan("monday: 09:00-10:00", "", """
                task: submit_form
                duration: 1h
                priority: high
                effort: moderate
                deadline: 2026-10-05 10:00
                """));

        assertEquals(List.of(new ScheduleWarning("submit_form", MON, "ends right at its deadline at 10:00")),
                schedule.warnings());
    }

    @Test
    void deadlinePassedDownFromDependent_warningNamesTheDependent() {
        // write_report is due mon 12:00, so research must end by 11:20 (09:20 with the buffer), leaving room
        // for its 10m break.
        Schedule schedule = schedule(plan("monday: 09:00-12:00", BREAK_10M, """
                task: research
                duration: 1h
                priority: high
                effort: moderate

                task: write_report
                duration: 30m
                priority: high
                effort: moderate
                deadline: 2026-10-05 12:00
                dependencies: research
                """));

        assertEquals(List.of(
                new ScheduleWarning("research", MON,
                        "ends at 10:00, which leaves little time for 'write_report' (which depends on it) "
                                + "before its deadline at 12:00"),
                new ScheduleWarning("write_report", MON, "ends at 10:40, only 1h20m before its deadline at 12:00")),
                schedule.warnings());
    }

    @Test
    void deadlinePassedDown_leavesRoomForTheDependencysBreak() {
        // report is due 17:00, so prep must end by 15:50: 16:00 would leave no time for its 10m break.
        // prep's best energy would be 15:00-16:00; it takes 14:45-15:45 instead, so report still fits
        // (at 16:00, all moderate energy, which beats 15:55 with 5 minutes of high).
        Schedule schedule = schedule(plan("monday: 14:30-17:00", BREAK_10M + """
                energy profile:
                default:
                15:00-16:00: high
                """, """
                task: prep
                duration: 1h
                priority: high
                effort: high

                task: report
                duration: 1h
                priority: high
                effort: moderate
                deadline: 2026-10-05 17:00
                dependencies: prep
                """));

        assertEquals(List.of(), schedule.unscheduled());
        assertEquals(List.of(entry(TASK, "prep", "14:45", "15:45"), entry(BREAK, "prep", "15:45", "15:55"),
                entry(TASK, "report", "16:00", "17:00"), entry(BREAK, "report", "17:00", "17:10")),
                schedule.entriesOn(MON));
        assertEquals(new ScheduleWarning("report", MON, "ends right at its deadline at 17:00"), schedule.warnings().get(1));
    }

    @Test
    void deadlinePassedDownFromDependent_unscheduledReasonNamesTheDependent() {
        Schedule schedule = schedule(plan("monday: 09:00-10:00", "", """
                task: research
                duration: 2h
                priority: high
                effort: moderate

                task: write_report
                duration: 30m
                priority: high
                effort: moderate
                deadline: 2026-10-05 17:00
                dependencies: research
                """));

        assertEquals(new UnscheduledTask("research", null, "no free slot long enough ending by 2026-10-05 16:30, "
                        + "so that 'write_report' (which depends on it) can meet its deadline", null),
                schedule.unscheduled().get(0));
    }

    @Test
    void taskTooLongForAnyFreeSlot_isUnscheduledWithReason() {
        Schedule schedule = schedule(plan("monday: 09:00-11:00", "", """
                task: long_one
                duration: 3h
                priority: high
                effort: moderate

                task: due_one
                duration: 3h
                priority: high
                effort: moderate
                deadline: 2026-10-05 17:00
                """));

        assertEquals(List.of(
                new UnscheduledTask("due_one", null, "no free slot long enough ending by 2026-10-05 17:00", null),
                new UnscheduledTask("long_one", null, "no free slot long enough in the period", null)), schedule.unscheduled());
    }

    @Test
    void dependencyNotScheduled_dependentIsUnscheduledToo_notesKept() {
        Schedule schedule = schedule(plan("monday: 09:00-11:00", "", """
                task: big
                duration: 3h
                priority: high
                effort: moderate
                note: "split it up?"

                task: after_big
                duration: 30m
                priority: high
                effort: moderate
                dependencies: big
                note: "after big is done"
                """));

        assertEquals(List.of(
                new UnscheduledTask("big", null, "no free slot long enough in the period", "split it up?"),
                new UnscheduledTask("after_big", null, "depends on 'big', which couldn't be scheduled", "after big is done")),
                schedule.unscheduled());
    }

    @Test
    void dependentStartsOnlyAfterItsDependencyEnds() {
        // prepare (low effort) picks the low-energy hour 11-12, so present can't start before 12:00;
        // there is no available time after that. A known limit of greedy: it never moves prepare earlier.
        Schedule schedule = schedule(plan("monday: 09:00-12:00", """
                energy profile:
                default:
                09:00-11:00: high
                11:00-12:00: low
                """, """
                task: prepare
                duration: 1h
                priority: low
                effort: low

                task: present
                duration: 1h
                priority: high
                effort: high
                dependencies: prepare
                """));

        assertEquals(List.of(entry(TASK, "prepare", "11:00", "12:00")), schedule.entriesOn(MON));
        assertEquals(List.of(new UnscheduledTask("present", null, "no free slot long enough after 'prepare' ends", null)),
                schedule.unscheduled());
    }

    @Test
    void repeatingCopyThatDoesntFitItsDay_isUnscheduledForThatDate() {
        // Only monday has availability, so the sunday copy has nowhere to go.
        Schedule schedule = schedule(plan("monday: 09:00-10:00", "", """
                task: stretch_break
                duration: 30m
                priority: low
                effort: low
                repeats: monday, sunday
                """));

        assertEquals(List.of(entry(TASK, "stretch_break", "09:00", "09:30")), schedule.entriesOn(MON));
        assertEquals(List.of(new UnscheduledTask("stretch_break", LocalDate.parse("2026-10-11"),
                "no free slot long enough on 2026-10-11", null)), schedule.unscheduled());
    }

    @Test
    void taskStartsRightAfterACommitmentAndBreak_offTheQuarterHour() {
        // warmup ends 09:33, plus the break: available from 09:43, the only start that fits before 11:33
        // (09:45 would end at 11:35).
        Schedule schedule = schedule(plan("monday: 09:00-11:33", BREAK_10M + """
                routines:
                routine: warmup
                time: 09:00
                repeats: monday
                activities:
                stretch: 33m
                """, """
                task: deep_work
                duration: 1h50m
                priority: high
                effort: moderate
                """));

        assertTrue(schedule.entriesOn(MON).contains(entry(TASK, "deep_work", "09:43", "11:33")),
                () -> "Got: " + schedule.entriesOn(MON));
    }

    @Test
    void nothingIsPlacedBeforeNow_whichIsRoundedUpToTheNextQuarterHour() {
        String plan = plan("monday: 09:00-18:00", "", """
                task: a
                duration: 1h
                priority: high
                effort: moderate
                """);

        assertEquals(List.of(entry(TASK, "a", "15:00", "16:00")),
                schedule(plan, MON.atTime(15, 0)).entriesOn(MON));
        assertEquals(List.of(entry(TASK, "a", "15:15", "16:15")),
                schedule(plan, MON.atTime(15, 7)).entriesOn(MON));
    }

    @Test
    void withoutABreakSetting_tasksFollowEachOtherDirectly() {
        Schedule schedule = schedule(plan("monday: 09:00-11:00", "", """
                task: first
                duration: 1h
                priority: high
                effort: moderate

                task: second
                duration: 1h
                priority: low
                effort: moderate
                """));

        assertEquals(List.of(entry(TASK, "first", "09:00", "10:00"), entry(TASK, "second", "10:00", "11:00")),
                schedule.entriesOn(MON));
    }

    @Test
    void taskBreak_replacesTheGlobalBreakAfterTheTask() {
        Schedule schedule = schedule(plan("monday: 09:00-11:40", BREAK_10M, """
                task: first
                duration: 1h
                priority: high
                effort: moderate
                break: 30m

                task: second
                duration: 1h
                priority: low
                effort: moderate
                """));

        assertEquals(List.of(entry(TASK, "first", "09:00", "10:00"), entry(BREAK, "first", "10:00", "10:30"),
                entry(TASK, "second", "10:30", "11:30"), entry(BREAK, "second", "11:30", "11:40")),
                schedule.entriesOn(MON));
    }

    @Test
    void taskBreakOfZero_letsTheNextTaskFollowDirectly() {
        Schedule schedule = schedule(plan("monday: 09:00-11:00", BREAK_10M, """
                task: first
                duration: 1h
                priority: high
                effort: moderate
                break: 0m

                task: second
                duration: 1h
                priority: low
                effort: moderate
                """));

        assertEquals(List.of(entry(TASK, "first", "09:00", "10:00"),
                entry(TASK, "second", "10:00", "11:00"), entry(BREAK, "second", "11:00", "11:10")),
                schedule.entriesOn(MON));
    }

    @Test
    void taskBreak_mustFitInFreeTime_unlikeTheGlobalBreak() {
        String task = """
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                """;

        Schedule strict = schedule(plan("monday: 09:00-10:00", "", task + "break: 30m\n"));
        assertEquals(List.of(), strict.entriesOn(MON));
        assertEquals(List.of(new UnscheduledTask("deep_work", null,
                "no free slot long enough for it and its 30m break in the period", null)), strict.unscheduled());

        Schedule lenient = schedule(plan("monday: 09:00-10:00", "settings:\nbreak: 30m\n", task));
        assertEquals(List.of(entry(TASK, "deep_work", "09:00", "10:00"), entry(BREAK, "deep_work", "10:00", "10:30")),
                lenient.entriesOn(MON));
    }

    @Test
    void taskBreak_isNotPartOfTheDeadline() {
        // The work ends right at the deadline; the break after it may go past the deadline.
        Schedule schedule = schedule(plan("monday: 09:00-11:00", "", """
                task: submit
                duration: 1h
                priority: high
                effort: moderate
                deadline: 2026-10-05 10:00
                break: 30m
                """));

        assertEquals(List.of(entry(TASK, "submit", "09:00", "10:00"), entry(BREAK, "submit", "10:00", "10:30")),
                schedule.entriesOn(MON));
        assertEquals(List.of(new ScheduleWarning("submit", MON, "ends right at its deadline at 10:00")),
                schedule.warnings());
    }

    private static final String STANDUP_AT_11 = BREAK_10M + """
            routines:
            routine: standup
            time: 11:00
            repeats: monday
            activities:
            talk: 30m
            """;

    @Test
    void beforeARoutine_onlyTheTasksOwnBreakIsKept() {
        // 09:30-10:30 plus its 30m break ends right at 11:00; nothing is kept before the routine itself.
        Schedule schedule = schedule(plan("monday: 09:30-12:00", STANDUP_AT_11, """
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                break: 30m
                """));

        assertEquals(List.of(entry(TASK, "deep_work", "09:30", "10:30"), entry(BREAK, "deep_work", "10:30", "11:00"),
                entry(ROUTINE, "standup", "11:00", "11:30")), schedule.entriesOn(MON));
    }

    @Test
    void taskBreakOfZero_mayRunRightUpToARoutine() {
        Schedule schedule = schedule(plan("monday: 10:00-12:00", STANDUP_AT_11, """
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                break: 0m
                """));

        assertEquals(List.of(entry(TASK, "deep_work", "10:00", "11:00"), entry(ROUTINE, "standup", "11:00", "11:30")),
                schedule.entriesOn(MON));
    }

    @Test
    void theGapBeforeATaskPlacedEarlier_isOnlyTheTaskBreak() {
        // report (deadline, so placed first) takes the high-energy hour 10-11; notes then fits before it only
        // because nothing is kept before report: 09:00-09:30 plus its 30m break ends right at 10:00.
        Schedule schedule = schedule(plan("monday: 09:00-11:00", BREAK_10M + """
                energy profile:
                default:
                10:00-11:00: high
                """, """
                task: report
                duration: 1h
                priority: high
                effort: high
                deadline: 2026-10-09 17:00

                task: notes
                duration: 30m
                priority: low
                effort: moderate
                break: 30m
                """));

        assertEquals(List.of(entry(TASK, "notes", "09:00", "09:30"), entry(BREAK, "notes", "09:30", "10:00"),
                entry(TASK, "report", "10:00", "11:00"), entry(BREAK, "report", "11:00", "11:10")),
                schedule.entriesOn(MON));
    }

    private static String routineAt(String name, String time) {
        return """
                routines:
                routine: %s
                time: %s
                repeats: monday
                activities:
                activity: 30m
                """.formatted(name, time);
    }

    @Test
    void aBreakIsNotCut_whileAnySlotKeepsIt_evenWithWorseEnergy() {
        // 09:30-10:30 is the high-energy hour, but only by cutting warmup's 30m break; 10:00 keeps it.
        Schedule schedule = schedule(plan("monday: 09:00-12:00", "settings:\nbreak: 30m\n" + routineAt("warmup", "09:00") + """
                energy profile:
                default:
                09:30-10:30: high
                10:30-12:00: low
                """, """
                task: deep_work
                duration: 1h
                priority: high
                effort: high
                """));

        assertEquals(List.of(entry(ROUTINE, "warmup", "09:00", "09:30"), entry(TASK, "deep_work", "10:00", "11:00"),
                entry(BREAK, "deep_work", "11:00", "11:30")), schedule.entriesOn(MON));
        assertEquals(List.of(), schedule.warnings());
    }

    @Test
    void lastResort_aTasksOwnGlobalBreakShrinks_onlyAsMuchAsNeeded() {
        // The only slots end at 09:55 (5m before standup) or 10:00: the smaller cut wins.
        Schedule schedule = schedule(plan("monday: 08:55-10:00", BREAK_10M + routineAt("standup", "10:00"), """
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                """));

        assertEquals(List.of(entry(TASK, "deep_work", "08:55", "09:55"), entry(BREAK, "deep_work", "09:55", "10:00"),
                entry(ROUTINE, "standup", "10:00", "10:30")), schedule.entriesOn(MON));
        assertEquals(List.of(new ScheduleWarning("deep_work", MON, "only 5m break after 'deep_work'")), schedule.warnings());
    }

    @Test
    void lastResort_aRoutinesBreakMayBeCut() {
        Schedule schedule = schedule(plan("monday: 10:30-11:30", BREAK_10M + routineAt("standup", "10:00"), """
                task: deep_work
                duration: 1h
                priority: high
                effort: moderate
                """));

        assertEquals(List.of(entry(ROUTINE, "standup", "10:00", "10:30"), entry(TASK, "deep_work", "10:30", "11:30"),
                entry(BREAK, "deep_work", "11:30", "11:40")), schedule.entriesOn(MON));
        assertEquals(List.of(new ScheduleWarning("standup", MON, "no break after 'standup'")), schedule.warnings());
    }

    @Test
    void lastResort_cutsTheGlobalBreak_butNeverATaskBreak() {
        String tasks = """
                task: first
                duration: 1h
                priority: high
                effort: moderate
                %s
                task: second
                duration: 1h
                priority: low
                effort: moderate
                """;

        Schedule global = schedule(plan("monday: 09:00-11:00", "settings:\nbreak: 30m\n", tasks.formatted("")));
        assertEquals(List.of(entry(TASK, "first", "09:00", "10:00"), entry(TASK, "second", "10:00", "11:00"),
                entry(BREAK, "second", "11:00", "11:30")), global.entriesOn(MON));
        assertEquals(List.of(new ScheduleWarning("first", MON, "no break after 'first'")), global.warnings());

        Schedule taskBreak = schedule(plan("monday: 09:00-11:00", "", tasks.formatted("break: 30m\n")));
        assertEquals(List.of(new UnscheduledTask("second", null, "no free slot long enough in the period", null)),
                taskBreak.unscheduled());
    }

    @Test
    void lastResort_aDependencysBreakMayBeCut_soItsDependentMeetsItsDeadline() {
        // prep can only end at 16:00, leaving no room for its 10m break before report has to start.
        Schedule schedule = schedule(plan("monday: 15:00-17:00", BREAK_10M, """
                task: prep
                duration: 1h
                priority: high
                effort: moderate

                task: report
                duration: 1h
                priority: high
                effort: moderate
                deadline: 2026-10-05 17:00
                dependencies: prep
                """));

        assertEquals(List.of(), schedule.unscheduled());
        assertEquals(List.of(entry(TASK, "prep", "15:00", "16:00"), entry(TASK, "report", "16:00", "17:00"),
                entry(BREAK, "report", "17:00", "17:10")), schedule.entriesOn(MON));
        assertTrue(schedule.warnings().contains(new ScheduleWarning("prep", MON, "no break after 'prep'")),
                () -> "Got: " + schedule.warnings());
    }

    private static final String LOW_ENERGY_11_TO_12 = "energy profile:\ndefault:\n11:00-12:00: low\n";

    private static String task(String name, String duration, String priority, String extra) {
        return "task: %s\nduration: %s\npriority: %s\neffort: moderate\n%s\n".formatted(name, duration, priority, extra);
    }

    // chore (low effort) is placed first, in the low-energy hour 11-12, where main later needs to be.
    private static String chore(String name, String priority, String deadline) {
        return "task: %s\nduration: 1h\npriority: %s\neffort: low\ndeadline: %s\n\n".formatted(name, priority, deadline);
    }

    @Test
    void bump_aLowerPriorityTaskMovesElsewhere() {
        Schedule schedule = schedule(plan("monday: 09:00-13:30", LOW_ENERGY_11_TO_12,
                task("prep", "1h", "critical", "") + task("main", "2h", "critical", "dependencies: prep")
                        + chore("chore", "low", "2026-10-05 12:00")));

        assertEquals(List.of(), schedule.unscheduled());
        assertEquals(List.of(entry(TASK, "prep", "09:00", "10:00"), entry(TASK, "chore", "10:30", "11:30"),
                entry(TASK, "main", "11:30", "13:30")), schedule.entriesOn(MON));
    }

    // prep (due 10:00) goes first at 09:00; chore then can't keep its buffer and takes the low-energy hour 11-12.
    private static String prepMainAndChore(String chorePriority) {
        return task("prep", "1h", "critical", "deadline: 2026-10-05 10:00") + task("main", "2h", "critical", "dependencies: prep")
                + chore("chore", chorePriority, "2026-10-05 12:00");
    }

    @Test
    void bump_aBlockerThatCantMove_isUnscheduled_andSoIsItsDependent() {
        Schedule schedule = schedule(plan("monday: 09:00-13:00", LOW_ENERGY_11_TO_12,
                prepMainAndChore("low") + task("follow", "30m", "low", "dependencies: chore")));

        assertEquals(List.of(
                new UnscheduledTask("chore", null, "moved out to make room for 'main' (higher priority), and no other slot was free", null),
                new UnscheduledTask("follow", null, "depends on 'chore', which couldn't be scheduled", null)),
                schedule.unscheduled());
        assertTrue(schedule.entriesOn(MON).contains(entry(TASK, "main", "10:00", "12:00")));
    }

    @Test
    void bump_neverAnEqualPriority() {
        Schedule schedule = schedule(plan("monday: 09:00-13:00", LOW_ENERGY_11_TO_12, prepMainAndChore("critical")));

        assertEquals(List.of("main"), schedule.unscheduled().stream().map(UnscheduledTask::name).toList());
    }

    @Test
    void bump_neverATaskSomethingPlacedDependsOn() {
        // Moving chore and after_chore would free 11-13 for main, but after_chore depends on chore.
        Schedule schedule = schedule(plan("monday: 09:00-13:00", LOW_ENERGY_11_TO_12,
                "task: chore\nduration: 1h\npriority: low\neffort: low\n\n" + task("after_chore", "30m", "low", "dependencies: chore")
                        + task("gate", "30m", "low", "") + task("main", "2h", "critical", "dependencies: gate")));

        assertEquals(List.of("main"), schedule.unscheduled().stream().map(UnscheduledTask::name).toList());
        assertTrue(schedule.entriesOn(MON).contains(entry(TASK, "chore", "11:00", "12:00")));
    }

    @Test
    void bump_onlyAfterCuttingABreakDidntWork() {
        Schedule schedule = schedule(plan("monday: 09:00-11:00", "settings:\nbreak: 30m\n",
                task("chore", "1h", "low", "deadline: 2026-10-05 11:00") + task("key", "1h", "critical", "")));

        assertEquals(List.of(), schedule.unscheduled());
        assertEquals(List.of(entry(TASK, "chore", "09:00", "10:00"), entry(TASK, "key", "10:00", "11:00"),
                entry(BREAK, "key", "11:00", "11:30")), schedule.entriesOn(MON));
    }

    @Test
    void tasksKeepABreakBetweenThem() {
        // Two 1h tasks in 09:00-11:10: the second can't start before 10:10 (10 minutes after the first).
        Schedule schedule = schedule(plan("monday: 09:00-11:10", BREAK_10M, """
                task: first
                duration: 1h
                priority: high
                effort: moderate

                task: second
                duration: 1h
                priority: low
                effort: moderate
                """));

        assertEquals(List.of(entry(TASK, "first", "09:00", "10:00"), entry(BREAK, "first", "10:00", "10:10"),
                entry(TASK, "second", "10:10", "11:10"), entry(BREAK, "second", "11:10", "11:20")),
                schedule.entriesOn(MON));
    }
}
