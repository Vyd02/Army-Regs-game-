package app.snailpace

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

enum class Mood { HAPPY, WEARY, DIZZY, HIDING }

/** Apps that are counted. [pagerIds] are known names of the app's reel pager; other pagers are recognised by shape. */
enum class Tracked(val pkg: String, val label: String, val pagerIds: List<String> = emptyList()) {
    INSTAGRAM("com.instagram.android", "Instagram Reels", listOf("clips_viewer_view_pager")),
    YOUTUBE("com.google.android.youtube", "YouTube Shorts", listOf("reel_recycler")),
    TIKTOK("com.zhiliaoapp.musically", "TikTok"),
    FACEBOOK("com.facebook.katana", "Facebook Reels"),
    SNAPCHAT("com.snapchat.android", "Snapchat Spotlight");

    companion object { fun of(pkg: String) = entries.find { it.pkg == pkg } }
}

/** Everything the app remembers: counts and seconds per day, plus settings. Stays on the phone. */
class Store(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("snailpace", Context.MODE_PRIVATE)

    fun add(pkg: String, reels: Int) = bump("c|${LocalDate.now()}|$pkg", reels)
    fun addSeconds(s: Int) = bump("s|${LocalDate.now()}", s)
    private fun bump(key: String, by: Int) = prefs.edit().putInt(key, prefs.getInt(key, 0) + by).apply()

    fun count(pkg: String, day: LocalDate = LocalDate.now()) = prefs.getInt("c|$day|$pkg", 0)
    fun total(day: LocalDate = LocalDate.now()): Int =
        prefs.all.entries.sumOf { (k, v) -> if (k.startsWith("c|$day|")) v as Int else 0 }

    /** Notes that counting was on today, so a day with no reels is kept as a real zero. */
    fun markDay() { val key = "d|${LocalDate.now()}"; if (key !in prefs) prefs.edit().putBoolean(key, true).apply() }

    /** Every recorded day. Nothing is ever deleted. */
    fun history(): History {
        val days = HashMap<LocalDate, Day>()
        for ((key, v) in prefs.all) {
            val part = key.split('|')
            if (part.size < 2 || part[0] !in setOf("c", "s", "d")) continue
            val date = runCatching { LocalDate.parse(part[1]) }.getOrNull() ?: continue
            val day = days[date] ?: Day()
            days[date] = when (part[0]) {
                "c" -> day.copy(reels = day.reels + v as Int)
                "s" -> day.copy(seconds = v as Int)
                else -> day
            }
        }
        return days
    }

    var limit by int("limit", 40)
    var bubble by bool("bubble")
    var nudge by bool("nudge")
    var bubbleX by int("bx", 24)
    var bubbleY by int("by", 220)

    /** The count at which the next nudge appears today. */
    var nextNudge: Int
        get() = prefs.getInt("n|${LocalDate.now()}", 0).coerceAtLeast(limit)
        set(v) = prefs.edit().putInt("n|${LocalDate.now()}", v).apply()

    private fun int(key: String, default: Int) = object : kotlin.properties.ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getInt(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int) = prefs.edit().putInt(key, value).apply()
    }
    private fun bool(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, true)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    }
}

fun moodFor(count: Int, limit: Int) = when {
    count >= limit -> Mood.HIDING
    count >= limit * .75 -> Mood.DIZZY
    count >= limit * .4 -> Mood.WEARY
    else -> Mood.HAPPY
}

fun snailRes(mood: Mood, frame: Int) = when (mood) {
    Mood.HAPPY -> if (frame == 0) R.drawable.snail_happy_0 else R.drawable.snail_happy_1
    Mood.WEARY -> if (frame == 0) R.drawable.snail_weary_0 else R.drawable.snail_weary_1
    Mood.DIZZY -> if (frame == 0) R.drawable.snail_dizzy_0 else R.drawable.snail_dizzy_1
    Mood.HIDING -> if (frame == 0) R.drawable.snail_hiding_0 else R.drawable.snail_hiding_1
}
