package app.snailpace

/**
 * Turns a pager's scroll events into "new reel" counts. No Android types, so it is unit tested.
 * One instance covers one visit to one pager.
 */
class ReelCounter {
    private var furthest = -1
    private var lastEvent = -SWIPE_GAP_MS

    /** [from] is the first visible page position, or -1 when the app does not report it. Returns reels to add. */
    fun onScroll(now: Long, from: Int): Int {
        val newSwipe = now - lastEvent >= SWIPE_GAP_MS
        lastEvent = now
        if (from < 0) return if (newSwipe) 1 else 0
        val before = furthest
        return when {
            // First event of a visit is the starting point. Position 1 means a quick flick already left reel 0.
            before < 0 -> { furthest = from; if (from == 1) 1 else 0 }
            // Going back over reels already counted, unless the feed was refreshed.
            from <= before -> { if (from == 0 || before - from > REFRESH_JUMP) furthest = from; 0 }
            else -> { furthest = from; (from - before).coerceAtMost(MAX_STEP) }
        }
    }

    companion object {
        const val SWIPE_GAP_MS = 300L
        const val REFRESH_JUMP = 5
        const val MAX_STEP = 3
    }
}
