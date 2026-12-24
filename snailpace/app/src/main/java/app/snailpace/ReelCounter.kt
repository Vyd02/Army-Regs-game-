package app.snailpace

import kotlin.math.roundToInt

/**
 * Turns a pager's scroll events into "new reel" counts. No Android types, so it is unit tested.
 * One instance covers one pager. Only reels further down than any seen so far count: going up never
 * counts, and neither does coming back down over the same reels.
 */
class ReelCounter {
    private var furthest = NONE
    private var last = NONE
    private var place = 0f        // position in pages, worked out from distance when the app reports no index
    private var lastEvent = -SWIPE_GAP_MS

    /**
     * [from] is the first visible page position, or -1 when the app does not report it.
     * [pages] is how far this event scrolled, in pages: positive is down to newer reels, negative is back up.
     * Returns reels to add.
     */
    fun onScroll(now: Long, from: Int, pages: Float): Int {
        val newSwipe = now - lastEvent >= SWIPE_GAP_MS
        lastEvent = now
        return if (from >= 0) byIndex(from, pages) else byDistance(newSwipe, pages)
    }

    private fun byIndex(from: Int, pages: Float): Int {
        val previous = last
        last = from
        return when {
            // First event is the starting point. Position 1 going down means a quick flick already left reel 0.
            previous == NONE -> { furthest = from; if (from == 1 && pages > 0) 1 else 0 }
            // Swiping up passes every reel on the way. A sudden drop means the feed was refreshed.
            previous - from >= REFRESH_DROP -> { furthest = from; 0 }
            from <= furthest -> 0
            else -> (from - furthest).also { furthest = from }.let { if (pages < 0) 0 else it.coerceAtMost(MAX_STEP) }
        }
    }

    private fun byDistance(newSwipe: Boolean, pages: Float): Int {
        if (furthest == NONE) furthest = 0
        if (newSwipe) place = place.roundToInt().toFloat() // a settled pager rests on a whole page
        place += pages
        val reached = (place + 1 - LANDED).toInt()
        if (reached <= furthest) return 0
        return (reached - furthest).also { furthest = reached }.coerceAtMost(MAX_STEP)
    }

    companion object {
        const val SWIPE_GAP_MS = 300L
        const val REFRESH_DROP = 3
        const val MAX_STEP = 3
        const val LANDED = .7f    // how much of the next reel must be in view before it counts
        private const val NONE = -1
    }
}
