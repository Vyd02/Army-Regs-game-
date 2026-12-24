package app.snailpace

import org.junit.Assert.assertEquals
import org.junit.Test

class ReelCounterTest {
    private var t = 0L
    private val c = ReelCounter()
    private fun at(from: Int, pages: Float = .5f): Int { t += 100; return c.onScroll(t, from, pages) }
    private fun up(from: Int) = at(from, -.5f)

    /** One settled swipe in an app that reports no positions. */
    private fun swipe(vararg pages: Float): Int { t += 1000; return pages.sumOf { t += 100; c.onScroll(t, -1, it) } }
    private fun down() = swipe(.3f, .4f, .3f)
    private fun back() = swipe(-.3f, -.4f, -.3f)

    @Test fun oneSwipeCountsOnce() = assertEquals(listOf(0, 0, 1, 0), listOf(at(0), at(0), at(1), at(1)))
    @Test fun quickFirstFlickCounts() = assertEquals(1, at(1))
    @Test fun openingMidListDoesNotCountTheBacklog() = assertEquals(listOf(0, 0, 1), listOf(at(40), at(40), at(41)))
    @Test fun fastSwipesAreNotLost() { at(0); assertEquals(2, at(2)) }
    @Test fun hugeJumpIsCapped() { at(0); assertEquals(3, at(50)) }
    @Test fun refreshStartsOver() { at(30); assertEquals(listOf(0, 1), listOf(at(0, 0f), at(1))) }

    @Test fun goingUpNeverCounts() { (0..8).forEach { at(it) }; assertEquals(0, (7 downTo 0).sumOf { up(it) }) }
    @Test fun comingBackDownCountsOnlyNewReels() {
        (0..8).forEach { at(it) }; (7 downTo 0).forEach { up(it) }
        assertEquals(0, (1..8).sumOf { at(it) }); assertEquals(1, at(9))
    }
    @Test fun firstMoveUpIsNotCounted() = assertEquals(0, up(1))
    @Test fun upwardMoveWithShiftedPositionsIsNotCounted() { at(4); assertEquals(0, up(6)) }

    @Test fun withoutPositionsEachSwipeDownCounts() = assertEquals(listOf(1, 1, 1), listOf(down(), down(), down()))
    @Test fun withoutPositionsGoingUpNeverCounts() {
        repeat(4) { down() }
        assertEquals(listOf(0, 0, 0), listOf(back(), back(), back()))
        assertEquals(listOf(0, 0, 0, 1), listOf(down(), down(), down(), down()))
    }
    @Test fun withoutPositionsSnapBackIsNotCounted() = assertEquals(listOf(0, 1), listOf(swipe(.4f, -.3f, -.1f), down()))
    @Test fun withoutPositionsDriftDoesNotBuildUp() = assertEquals(20, (1..20).sumOf { swipe(.3f, .35f, .3f) })
}
