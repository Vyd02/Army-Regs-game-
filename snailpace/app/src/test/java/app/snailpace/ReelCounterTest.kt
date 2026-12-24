package app.snailpace

import org.junit.Assert.assertEquals
import org.junit.Test

class ReelCounterTest {
    private var t = 0L
    private val c = ReelCounter()
    private fun at(from: Int, wait: Long = 100): Int { t += wait; return c.onScroll(t, from) }

    @Test fun oneSwipeCountsOnce() = assertEquals(listOf(0, 0, 1, 0), listOf(at(0), at(0), at(1), at(1)))
    @Test fun quickFirstFlickCounts() = assertEquals(1, at(1))
    @Test fun openingMidListDoesNotCountTheBacklog() = assertEquals(listOf(0, 0, 1), listOf(at(40), at(40), at(41)))
    @Test fun goingBackIsNotCountedAgain() {
        at(0); at(1); at(2)
        assertEquals(listOf(0, 0, 0, 1), listOf(at(1), at(1), at(2), at(3)))
    }
    @Test fun fastSwipesAreNotLost() { at(0); assertEquals(2, at(2)) }
    @Test fun refreshStartsOver() { at(30); assertEquals(listOf(0, 1), listOf(at(0), at(1))) }
    @Test fun hugeJumpIsCapped() { at(0); assertEquals(3, at(50)) }
    @Test fun withoutPositionsCountsBursts() =
        assertEquals(listOf(1, 0, 0, 1, 0), listOf(at(-1), at(-1), at(-1), at(-1, wait = 600), at(-1)))
}
