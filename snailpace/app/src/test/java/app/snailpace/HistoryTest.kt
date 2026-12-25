package app.snailpace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class HistoryTest {
    private val today = LocalDate.of(2026, 3, 3)
    /** Counts ending yesterday, newest first; null is a day that was not counted. */
    private fun past(vararg n: Int?): History =
        n.withIndex().filter { it.value != null }.associate { (i, v) -> today.minusDays(i + 1L) to Day(v!!) }
    private fun weeks(now: Int, before: Int) = past(*Array(7) { now }, *Array(7) { before })

    @Test fun fewerReelsIsBetter() = weeks(30, 40).trend(today).run { assertEquals(Direction.BETTER, direction); assertEquals("Down 25%", title) }
    @Test fun moreReelsIsWorse() = weeks(60, 40).trend(today).run { assertEquals(Direction.WORSE, direction); assertEquals("Up 50%", title) }
    @Test fun smallChangeIsSteady() = assertEquals(Direction.STEADY, weeks(41, 40).trend(today).direction)
    @Test fun fromZero() = assertEquals("Up from zero", weeks(5, 0).trend(today).title)
    @Test fun todayIsNotJudged() = assertEquals("Down 25%", (weeks(30, 40) + (today to Day(900))).trend(today).title)
    @Test fun uncountedDaysAreNotZeros() =
        assertEquals(Direction.STEADY, past(40, null, null, 40, null, null, 40, 40, 40, 40, 40, 40, 40, 40).trend(today).direction)
    @Test fun countedZeroDaysDoHelp() = assertEquals(Direction.BETTER, past(40, 0, 0, 40, 0, 0, 40, 40, 40, 40, 40, 40, 40, 40).trend(today).direction)
    @Test fun earlyDaysCompareYesterday() = assertEquals("10 fewer yesterday", past(20, 30).trend(today).title)
    @Test fun nothingYet() = assertEquals(Direction.UNKNOWN, past().trend(today).direction)
    @Test fun averageSkipsMissingDays() { assertEquals(20.0, past(10, null, 30).average(today.minusDays(1), 7)!!, 0.0); assertNull(past().average(today, 7)) }
}
