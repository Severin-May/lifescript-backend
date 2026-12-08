package com.lifescript.scheduler;

import com.lifescript.model.TimeRange;
import com.lifescript.scheduler.DayCalendar.Block;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.lifescript.TestPlans.build;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DayCalendarTest {

    private static final int STEP = 15 * 60;
    private static final int HOUR = 60 * 60;
    private static final Duration NONE = Duration.ZERO;
    private static final Duration TEN = Duration.ofMinutes(10);
    private static final Duration THIRTY = Duration.ofMinutes(30);

    private static TimeRange range(String start, String end) {
        return new TimeRange(LocalTime.parse(start), LocalTime.parse(end));
    }

    private static DayCalendar calendar(TimeRange free, Block... fixed) {
        return new DayCalendar(List.of(free), List.of(fixed));
    }

    private static List<String> times(List<Integer> seconds) {
        return seconds.stream().map(second -> LocalTime.ofSecondOfDay(second).toString()).toList();
    }

    @Test
    void candidateStarts_rangeStartThenEveryStep() {
        assertEquals(List.of("07:35", "07:45", "08:00"),
                times(calendar(range("07:35", "09:00")).candidateStarts(HOUR, STEP)));
    }

    @Test
    void candidateStarts_resumeRightAfterABlocksBreak() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("08:00", "09:00"), TEN, true));

        assertEquals(List.of("09:10", "09:15", "09:30", "09:45", "10:00", "10:15", "10:30", "10:45", "11:00"),
                times(day.candidateStarts(HOUR, STEP)));
    }

    @Test
    void candidateStarts_resumeRightAtTheEndOfABlockWithoutBreak() {
        DayCalendar day = calendar(range("08:00", "10:00"), new Block(range("08:00", "09:00"), NONE, true));

        assertEquals(List.of("09:00"), times(day.candidateStarts(HOUR, STEP)));
    }

    @Test
    void candidateStarts_noneWhenNothingIsLongEnough() {
        assertEquals(List.of(), calendar(range("08:00", "08:30")).candidateStarts(HOUR, STEP));
    }

    @Test
    void fits_onlyInsideFreeTime() {
        DayCalendar day = calendar(range("08:00", "12:00"));

        assertTrue(day.fits(range("09:00", "10:00"), NONE, NONE));
        assertFalse(day.fits(range("11:30", "12:30"), NONE, NONE));
        assertFalse(day.fits(range("07:30", "08:30"), NONE, NONE));
    }

    @Test
    void fits_notOverABlock() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("09:00", "10:00"), NONE, true));

        assertFalse(day.fits(range("09:30", "10:30"), NONE, NONE));
        assertFalse(day.fits(range("08:30", "09:30"), NONE, NONE));
    }

    @Test
    void fits_afterABlock_onlyOnceItsBreakIsOver() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("09:00", "10:00"), TEN, true));

        assertFalse(day.fits(range("10:05", "11:00"), NONE, NONE));
        assertTrue(day.fits(range("10:10", "11:00"), NONE, NONE));
    }

    @Test
    void fits_beforeABlock_onlyIfItsOwnBreakEndsInTime() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("11:00", "11:30"), TEN, true));

        assertTrue(day.fits(range("09:50", "10:50"), NONE, TEN));
        assertFalse(day.fits(range("09:55", "10:55"), NONE, TEN));
        // Nothing is kept before the block itself: without a break of its own a task may run right up to it.
        assertTrue(day.fits(range("10:00", "11:00"), NONE, NONE));
    }

    @Test
    void fits_taskBreakMustBeInFreeTime_globalBreakMayRunIntoUnavailableTime() {
        DayCalendar day = calendar(range("08:00", "12:00"));

        assertFalse(day.fits(range("11:00", "12:00"), THIRTY, THIRTY));
        assertTrue(day.fits(range("11:00", "12:00"), NONE, TEN));
    }

    @Test
    void fits_aTaskEndingAtMidnight_withABreak() {
        assertTrue(calendar(range("22:00", "00:00")).fits(range("23:00", "00:00"), NONE, TEN));
    }

    @Test
    void theGapDoesNotDependOnWhichTaskWasPlacedFirst() {
        // b (10:00-11:00) first, then a with a 30m task break before it.
        DayCalendar bFirst = calendar(range("08:00", "12:00"), new Block(range("10:00", "11:00"), TEN, true));
        assertTrue(bFirst.fits(range("09:00", "09:30"), THIRTY, THIRTY));
        assertFalse(bFirst.fits(range("09:05", "09:35"), THIRTY, THIRTY));

        // a first, then b after it: the same 30m gap.
        DayCalendar aFirst = calendar(range("08:00", "12:00"), new Block(range("09:00", "09:30"), THIRTY, false));
        assertTrue(aFirst.fits(range("10:00", "11:00"), NONE, TEN));
        assertFalse(aFirst.fits(range("09:55", "10:55"), NONE, TEN));
    }

    @Test
    void place_makesLaterChecksSeeTheTask() {
        DayCalendar day = calendar(range("08:00", "12:00"));
        day.place(new Block(range("09:00", "10:00"), TEN, true));

        assertFalse(day.fits(range("09:30", "10:30"), NONE, NONE));
        assertEquals("10:10", times(day.candidateStarts(HOUR, STEP)).get(1));
    }

    private static final Duration FIVE = Duration.ofMinutes(5);

    @Test
    void breakCut_isZeroWhereEveryBreakIsKept() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("10:00", "10:30"), TEN, true));

        assertEquals(Optional.of(NONE), day.breakCut(range("10:40", "11:40"), NONE, TEN));
        assertEquals(Optional.of(NONE), day.breakCut(range("08:50", "09:50"), NONE, TEN));
    }

    @Test
    void breakCut_ofTheGlobalBreakBeforeIt_partlyOrFully() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("10:00", "10:30"), TEN, true));

        assertEquals(Optional.of(FIVE), day.breakCut(range("10:35", "11:35"), NONE, NONE));
        assertEquals(Optional.of(TEN), day.breakCut(range("10:30", "11:30"), NONE, NONE));
        assertFalse(day.fits(range("10:35", "11:35"), NONE, NONE));
    }

    @Test
    void breakCut_ofItsOwnGlobalBreak_beforeTheNextBlock() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("10:00", "10:30"), TEN, true));

        assertEquals(Optional.of(FIVE), day.breakCut(range("08:55", "09:55"), NONE, TEN));
        assertEquals(Optional.of(TEN), day.breakCut(range("09:00", "10:00"), NONE, TEN));
    }

    @Test
    void breakCut_bothSidesAddUp() {
        DayCalendar day = calendar(range("08:00", "12:00"),
                new Block(range("09:00", "09:30"), TEN, true), new Block(range("10:30", "11:00"), TEN, true));

        // 09:35-10:25: 5m of the first block's break and 5m of its own before the second.
        assertEquals(Optional.of(TEN), day.breakCut(range("09:35", "10:25"), NONE, TEN));
    }

    @Test
    void breakCut_neverCutsATaskBreak() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("10:00", "10:30"), THIRTY, false));

        assertEquals(Optional.empty(), day.breakCut(range("10:45", "11:30"), NONE, NONE));
        assertEquals(Optional.of(NONE), day.breakCut(range("11:00", "11:30"), NONE, NONE));
        // Its own task break before the next block isn't cut either.
        assertEquals(Optional.empty(), day.breakCut(range("08:45", "09:45"), THIRTY, THIRTY));
    }

    @Test
    void breakCut_impossibleWhereItOverlapsOrLeavesFreeTime() {
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("10:00", "10:30"), TEN, true));

        assertEquals(Optional.empty(), day.breakCut(range("09:30", "10:15"), NONE, NONE));
        assertEquals(Optional.empty(), day.breakCut(range("11:30", "12:30"), NONE, NONE));
    }

    @Test
    void breakCut_onlyTheNearestBlockBeforeCounts() {
        // a (break 0m) follows the routine directly, cutting its break; a task right after a only meets a.
        DayCalendar day = calendar(range("08:00", "12:00"), new Block(range("09:00", "09:30"), TEN, true));
        day.place(new Block(range("09:30", "09:35"), NONE, false));

        assertEquals(Optional.of(NONE), day.breakCut(range("09:35", "10:35"), NONE, NONE));
        assertTrue(day.fits(range("09:35", "10:35"), NONE, NONE));
    }

    @Test
    void candidateStarts_withShrinkingBreaks_resumeRightAtABlocksEnd_exceptAfterATaskBreak() {
        DayCalendar global = calendar(range("08:00", "10:00"), new Block(range("08:00", "09:00"), TEN, true));
        assertEquals(List.of("09:00"), times(global.candidateStarts(HOUR, STEP, true)));
        assertEquals(List.of(), times(global.candidateStarts(HOUR, STEP, false)));

        DayCalendar taskBreak = calendar(range("08:00", "10:30"), new Block(range("08:00", "09:00"), THIRTY, false));
        assertEquals(List.of("09:30"), times(taskBreak.candidateStarts(HOUR, STEP, true)));
    }

    // TestPlans.TODAY is Monday 2024-01-01; the period starts the day before.
    @Test
    void forPeriod_routinesAndEventsAreBlocks_freeTimeIsNotPadded_thePastIsCut() {
        Map<LocalDate, DayCalendar> calendars = DayCalendar.forPeriod(build("""
                plan: p
                period: 2023-12-31 to 2024-01-02

                settings:
                    break: 10m

                availability:
                    sunday: 09:00-17:00
                    monday: 09:00-17:00
                    tuesday: 09:00-17:00

                routines:
                    routine: lunch
                        time: 12:00
                        repeats: daily
                        activities:
                            eat: 30m

                events:
                    event: call
                        date: 2024-01-02
                        time: 15:00-16:00

                tasks:
                    task: a
                        duration: 1h
                        priority: high
                        effort: high
                """), LocalDateTime.parse("2024-01-01T10:15"));

        assertEquals(List.of(), calendars.get(LocalDate.parse("2023-12-31")).candidateStarts(HOUR, STEP));

        DayCalendar monday = calendars.get(LocalDate.parse("2024-01-01"));
        assertEquals("10:15", times(monday.candidateStarts(HOUR, STEP)).get(0));
        assertTrue(monday.fits(range("11:00", "11:50"), NONE, TEN));
        assertFalse(monday.fits(range("11:00", "11:55"), NONE, TEN));
        assertFalse(monday.fits(range("12:30", "13:30"), NONE, TEN));
        assertTrue(monday.fits(range("12:40", "13:40"), NONE, TEN));

        DayCalendar tuesday = calendars.get(LocalDate.parse("2024-01-02"));
        assertEquals("09:00", times(tuesday.candidateStarts(HOUR, STEP)).get(0));
        assertTrue(tuesday.fits(range("14:00", "15:00"), NONE, NONE));
        assertFalse(tuesday.fits(range("16:05", "17:00"), NONE, NONE));
        assertTrue(tuesday.fits(range("16:10", "17:00"), NONE, NONE));
    }
}
