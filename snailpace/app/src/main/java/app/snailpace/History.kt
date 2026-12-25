package app.snailpace

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** One recorded day. A day with no [Day] in the history was not counted, which is different from a count of 0. */
data class Day(val reels: Int = 0, val seconds: Int = 0)

typealias History = Map<LocalDate, Day>

/** Average reels over the [days] days ending on [last], using recorded days only. Null when none were recorded. */
fun History.average(last: LocalDate, days: Int): Double? =
    (0L until days).mapNotNull { this[last.minusDays(it)]?.reels }.takeIf { it.isNotEmpty() }?.average()

private fun History.recorded(last: LocalDate, days: Int) = (0L until days).count { last.minusDays(it) in this }

enum class Direction { BETTER, WORSE, STEADY, UNKNOWN }
data class Trend(val direction: Direction, val title: String, val detail: String)

/** Compares the last 7 full days with the 7 before. Today is left out because it is not finished. */
fun History.trend(today: LocalDate): Trend {
    val yesterday = today.minusDays(1)
    val weekAgo = yesterday.minusDays(7)
    if (recorded(yesterday, 7) < MIN_DAYS || recorded(weekAgo, 7) < MIN_DAYS) return earlyTrend(yesterday)
    val now = average(yesterday, 7)!!
    val before = average(weekAgo, 7)!!
    val detail = "${now.roundToInt()} reels a day over the last 7 days, ${before.roundToInt()} a day the 7 days before."
    if (before == 0.0) return if (now == 0.0) Trend(Direction.STEADY, "Still at zero", detail) else Trend(Direction.WORSE, "Up from zero", detail)
    val pct = ((now - before) / before * 100).roundToInt()
    return when {
        abs(pct) < STEADY_PCT -> Trend(Direction.STEADY, "Holding steady", detail)
        pct < 0 -> Trend(Direction.BETTER, "Down ${-pct}%", "Improving. $detail")
        else -> Trend(Direction.WORSE, "Up $pct%", "Getting worse. $detail")
    }
}

/** Until there are two weeks to compare, compare the last two full days. */
private fun History.earlyTrend(yesterday: LocalDate): Trend {
    val later = "Week by week comparison starts once there are at least $MIN_DAYS recorded days in each of two weeks."
    val a = this[yesterday]?.reels
    val b = this[yesterday.minusDays(1)]?.reels
    if (a == null || b == null) return Trend(Direction.UNKNOWN, "Building your record", "Every day is saved from here on. $later")
    val title = when { a < b -> "${b - a} fewer yesterday"; a > b -> "${a - b} more yesterday"; else -> "Same as the day before" }
    return Trend(when { a < b -> Direction.BETTER; a > b -> Direction.WORSE; else -> Direction.STEADY }, title,
        "$a yesterday, $b the day before. $later")
}

private const val MIN_DAYS = 3
private const val STEADY_PCT = 5
