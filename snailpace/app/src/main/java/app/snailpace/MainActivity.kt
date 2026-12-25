package app.snailpace

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.roundToInt

private val Ink = Color(0xFF231432)
private val Leaf = Color(0xFFAEE05C)
private val Moss = Color(0xFF6FA82E)
private val Coral = Color(0xFFE83E68)
private val CoralText = Color(0xFFFF8596) // lighter coral, readable on ink
private val Butter = Color(0xFFFFF0B0)
private val Plum = Color(0xFF3A2450)
private val Lilac = Color(0xFFCDBBDD)
private val Titan = FontFamily(Font(R.font.titan_one))
@OptIn(ExperimentalTextApi::class) // the file is a variable font: without a setting it draws at its thinnest weight
private val Outfit = FontFamily(listOf(400, 500, 600, 700).map {
    Font(R.font.outfit, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

class MainActivity : ComponentActivity() {
    private var counting by mutableStateOf(false)
    private var changes by mutableIntStateOf(0)
    private lateinit var store: Store
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        store = Store(this)
        setContent {
            CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = Outfit, fontSize = 16.sp, lineHeight = 23.sp, color = Color.White)) {
                Home(remember(changes) { Snapshot(store) }, store, counting)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        counting = serviceOn(this)
        changes++ // the day may have changed
        store.prefs.registerOnSharedPreferenceChangeListener(listener)
    }
    override fun onPause() { store.prefs.unregisterOnSharedPreferenceChangeListener(listener); super.onPause() }
}

/** What the screen shows, read from the store in one go. */
private class Snapshot(store: Store) {
    val today: LocalDate = LocalDate.now()
    val history = store.history()
    val day = history[today] ?: Day()
    val apps = Tracked.entries.map { it to store.count(it.pkg) }.sortedByDescending { it.second }
    val limit = store.limit
    val bubble = store.bubble
    val nudge = store.nudge
}

private fun serviceOn(c: Context): Boolean {
    val me = ComponentName(c, SnailService::class.java)
    return Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == me }
}

@Composable private fun Title(s: String, size: TextUnit = 24.sp, color: Color = Color.White, modifier: Modifier = Modifier) =
    Text(s, modifier, color = color, fontFamily = Titan, fontSize = size, lineHeight = size * 1.1f)

@Composable private fun Home(s: Snapshot, store: Store, counting: Boolean) {
    val total = s.day.reels
    val limit = s.limit
    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState(), true)) {
        Hero(total, limit)
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp).padding(horizontal = 20.dp)
            .padding(top = 28.dp).navigationBarsPadding().padding(bottom = 28.dp), Arrangement.spacedBy(36.dp)) {
            if (!counting) Setup()
            Progress(s.history, s.today, limit)
            EveryDay(s.history, s.today)
            Trail(total, s.day.seconds)
            Apps(s.apps, total)
            Options(s, store)
            Text("Counts stay on this phone. Snailpace has no internet permission, and it only listens for scrolling in the five apps above.",
                color = Lilac, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

@Composable private fun Hero(total: Int, limit: Int) {
    val mood = moodFor(total, limit)
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(520); frame = 1 - frame } }
    val left = limit - total
    Column(Modifier.fillMaxWidth().background(Leaf).statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Title("Snailpace", 20.sp, Ink, Modifier.padding(top = 14.dp))
        Title("$total", 112.sp, Ink, Modifier.padding(top = 10.dp))
        Title(if (total == 1) "reel today" else "reels today", 24.sp, Ink)
        Text(when {
            left > 0 -> "$left left before your limit of $limit"
            left == 0 -> "That's your limit for today"
            else -> "${-left} past your limit of $limit"
        }, Modifier.padding(top = 6.dp), color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Medium)

        // The snail crawls from the left edge to the flag as the count nears the limit.
        val progress by animateFloatAsState((total / limit.toFloat()).coerceIn(0f, 1f), label = "crawl")
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 18.dp).height(188.dp)) {
            val snailW = 210.dp
            val trackEnd = maxWidth - 62.dp - snailW * (if (mood == Mood.HIDING) .64f else 1f) // the hiding sprite is shorter
            Ground(Modifier.fillMaxSize())
            Flag(Modifier.align(Alignment.BottomEnd).padding(end = 22.dp, bottom = 35.dp))
            Pixels(snailRes(mood, frame), snailW,
                Modifier.align(Alignment.BottomStart).offset(x = 8.dp + trackEnd.coerceAtLeast(0.dp) * progress).padding(bottom = 35.dp),
                when (mood) { Mood.HAPPY -> "Happy snail"; Mood.WEARY -> "Tired snail"; Mood.DIZZY -> "Dizzy snail"; Mood.HIDING -> "Snail hiding in its shell" })
        }
    }
}

@Composable private fun Pixels(res: Int, width: Dp, modifier: Modifier = Modifier, label: String? = null) =
    Image(androidx.compose.ui.graphics.painter.BitmapPainter(ImageBitmap.imageResource(res), filterQuality = FilterQuality.None),
        label, modifier.size(width, width * 42 / 60), contentScale = ContentScale.FillBounds)

@Composable private fun Ground(modifier: Modifier) = Canvas(modifier) {
    val p = 3.5.dp.toPx()
    val top = size.height - 38.dp.toPx()
    // rolling bushes behind
    var x = 0f; var i = 0
    while (x < size.width) {
        val h = (7 + 4 * kotlin.math.sin(i * .21) + 3 * kotlin.math.sin(i * .53 + 1)).toInt() * p
        drawRect(Color(0xFF93CB43), Offset(x, top - h), Size(p, h + p)); x += p; i++
    }
    drawRect(Moss, Offset(0f, top), Size(size.width, size.height - top))
    drawRect(Color(0xFF4F7F22), Offset(0f, size.height - 4 * p), Size(size.width, 4 * p))
    x = 0f; i = 0
    while (x < size.width) {   // grass blades and soil flecks
        val n = (i * 7919 + 13) % 11
        if (n < 4) drawRect(Moss, Offset(x, top - (n % 3 + 1) * p), Size(p, (n % 3 + 1) * p))
        if (n in 4..5) drawRect(Color(0xFF5B9126), Offset(x, top + (n - 1) * p), Size(2 * p, p))
        if (n == 7) drawRect(Color(0xFF85BF3A), Offset(x, top + 2 * p), Size(p, 2 * p))
        x += p; i++
    }
}

@Composable private fun Flag(modifier: Modifier) = Canvas(modifier.size(28.dp, 84.dp)) {
    val p = 3.5.dp.toPx()
    drawRect(Ink, Offset(0f, 0f), Size(p, size.height))
    for (r in 0..4) for (c in 0..5) drawRect(if ((r + c) % 2 == 0) Ink else Color.White, Offset(p * (c + 1), p * r), Size(p, p))
}

@Composable private fun Setup() {
    val c = LocalContext.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Butter).padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Title("Turn on counting", 26.sp, Ink)
        Text("Snailpace uses Android's accessibility access to notice when you swipe to a new reel in Instagram, YouTube, TikTok, Facebook or Snapchat. It saves only the daily count and time, never what you watch.", color = Ink)
        Text("In the next screen, open Snailpace reel counter (it may be under Installed or Downloaded apps) and switch it on.", color = Ink)
        Btn("Open accessibility settings", Coral, Color.White) { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        if (Build.VERSION.SDK_INT >= 33) {
            Text("Switch greyed out, or “Restricted setting”? Try it once first, then open app info, tap the three dots at the top right and choose Allow restricted settings.", color = Ink, fontSize = 15.sp)
            Btn("Open app info", Color.White, Ink) {
                c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", c.packageName, null)))
            }
        }
    }
}

@Composable private fun Btn(label: String, fill: Color, color: Color, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(fill).border(3.dp, Ink, RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), Alignment.Center) {
        Text(label, color = color, fontFamily = Titan, fontSize = 17.sp, textAlign = TextAlign.Center)
    }

@Composable private fun Trail(total: Int, seconds: Int) {
    val m = LocalContext.current.resources.displayMetrics
    val meters = total * m.heightPixels / m.ydpi * .0254f
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Title(if (total == 0) "Your thumb is well rested" else "Your thumb went ${if (meters < 100) "%.1f".format(meters) else meters.roundToInt().toString()} m", 28.sp)
        Text(if (total == 0) "Nothing scrolled yet today. The snail approves."
            else "A garden snail, at about 1 mm a second, would need ${span((meters * 1000).toInt())} to cover that. You spent ${span(seconds)} watching.", color = Lilac)
    }
}

private fun span(s: Int) = when {
    s < 60 -> "under a minute"
    s < 3600 -> "${s / 60} min"
    else -> "${s / 3600} h ${s % 3600 / 60} min"
}

private enum class Range(val label: String, val bars: Int, val daysPerBar: Int) {
    WEEK("7 days", 7, 1), MONTH("30 days", 30, 1), QUARTER("12 weeks", 12, 7)
}
private class Bar(val from: LocalDate, val to: LocalDate, val value: Int?)

private fun date(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("MMM d"))
private fun reels(n: Int) = if (n == 1) "1 reel" else "$n reels"

@Composable private fun Progress(history: History, today: LocalDate, limit: Int) {
    var range by rememberSaveable { mutableStateOf(Range.WEEK) }
    var picked by rememberSaveable { mutableIntStateOf(-1) }
    val trend = history.trend(today)
    val bars = (range.bars - 1 downTo 0).map { i ->
        val to = today.minusDays(i.toLong() * range.daysPerBar)
        Bar(to.minusDays(range.daysPerBar - 1L), to, history.average(to, range.daysPerBar)?.roundToInt())
    }
    Column {
        Title("Are you slowing down?")
        Title(trend.title, 40.sp, when (trend.direction) { Direction.BETTER -> Leaf; Direction.WORSE -> CoralText; else -> Butter }, Modifier.padding(top = 10.dp))
        Text(trend.detail, Modifier.padding(top = 6.dp, bottom = 20.dp), color = Lilac)

        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Plum).padding(4.dp)) {
            Range.entries.forEach { r ->
                Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(11.dp)).background(if (r == range) Leaf else Plum)
                    .selectable(r == range, role = Role.Tab) { range = r; picked = -1 }, Alignment.Center) {
                    Text(r.label, color = if (r == range) Ink else Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        val sel = bars.getOrNull(picked)
        val average = history.average(today, range.bars * range.daysPerBar)?.roundToInt()
        Text(when {
            sel != null -> (if (sel.from == sel.to) date(sel.to) else "${date(sel.from)} to ${date(sel.to)}") + ": " +
                (if (sel.value == null) "not counted" else reels(sel.value) + if (range == Range.QUARTER) " a day" else "")
            average == null -> "Nothing recorded yet."
            else -> "Average ${reels(average)} a day. Tap a bar for its number."
        }, Modifier.padding(top = 14.dp, bottom = 12.dp))
        Chart(bars, limit, range, today, picked) { picked = if (picked == it) -1 else it }
        Text("The line is your limit of $limit.", Modifier.padding(top = 10.dp), color = Lilac, fontSize = 14.sp)
    }
}

@Composable private fun Chart(bars: List<Bar>, limit: Int, range: Range, today: LocalDate, picked: Int, pick: (Int) -> Unit) {
    val top = maxOf(bars.maxOf { it.value ?: 0 }, limit) * 1.1f
    val week = range == Range.WEEK
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().padding(top = BAR - (BAR - 20.dp) * (limit / top)).height(2.dp).background(Butter))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (week) 8.dp else if (range == Range.MONTH) 3.dp else 5.dp), Alignment.Bottom) {
            bars.forEachIndexed { i, b ->
                val name = if (b.to == today) "Today" else b.to.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault())
                Column(Modifier.weight(1f).selectable(i == picked) { pick(i) }
                    .semantics(true) { contentDescription = "${date(b.to)}, ${b.value?.let(::reels) ?: "not counted"}" }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(BAR), Alignment.BottomCenter) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            if (week) Text(b.value?.toString() ?: "–", Modifier.background(Ink).padding(horizontal = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                            Box(Modifier.fillMaxWidth().height(((BAR - 20.dp) * ((b.value ?: 0) / top)).coerceAtLeast(3.dp))
                                .background(when { i == picked -> Color.White; b.value == null -> Plum; b.value >= limit -> Coral; else -> Leaf },
                                    RoundedCornerShape(topStart = if (week) 6.dp else 3.dp, topEnd = if (week) 6.dp else 3.dp)))
                        }
                    }
                    if (week) Text(name, Modifier.padding(top = 6.dp), fontSize = 13.sp, lineHeight = 18.sp,
                        color = if (b.to == today) Color.White else Lilac, softWrap = false, overflow = TextOverflow.Visible)
                }
            }
        }
    }
    if (!week) Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
        Text(date(bars.first().from), color = Lilac, fontSize = 13.sp); Text("Today", fontSize = 13.sp)
    }
}
private val BAR = 150.dp

/** Every recorded day, newest first, each compared with the recorded day before it. */
@Composable private fun EveryDay(history: History, today: LocalDate) {
    var shown by rememberSaveable { mutableIntStateOf(7) }
    val days = remember(history) { history.keys.sortedDescending() }
    if (days.isEmpty()) return
    Column {
        Title("Every day")
        Text(if (days.size == 1) "1 day recorded" else "${days.size} days recorded since ${date(days.last())}", Modifier.padding(top = 4.dp, bottom = 8.dp), color = Lilac)
        days.take(shown).forEachIndexed { i, d ->
            val day = history.getValue(d)
            val change = days.getOrNull(i + 1)?.let { day.reels - history.getValue(it).reels }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(true) {}, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (d == today) "Today" else d.format(DateTimeFormatter.ofPattern(if (d.year == today.year) "EEE, MMM d" else "MMM d, yyyy")), fontWeight = FontWeight.SemiBold)
                    Text(if (day.seconds == 0) "No time watching" else "${span(day.seconds)} watching".replaceFirstChar(Char::uppercase), color = Lilac, fontSize = 14.sp, lineHeight = 19.sp)
                }
                Text(when { d == today -> "so far"; change == null -> "first day"; change < 0 -> "${-change} fewer"; change > 0 -> "$change more"; else -> "same" },
                    color = when { d == today || change == null || change == 0 -> Lilac; change < 0 -> Leaf; else -> CoralText }, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Title("${day.reels}", 24.sp, modifier = Modifier.width(68.dp).wrapContentWidth(Alignment.End))
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Plum))
        }
        if (days.size > shown) Box(Modifier.padding(top = 14.dp)) { Btn("Show older days", Plum, Color.White) { shown += 30 } }
    }
}

@Composable private fun Apps(apps: List<Pair<Tracked, Int>>, total: Int) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Title("Where they went today")
    apps.forEach { (app, n) ->
        Column {
            Row { Text(app.label, Modifier.weight(1f)); Text("$n", fontWeight = FontWeight.Bold) }
            Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Plum)) {
                if (n > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(n / total.toFloat()).background(Leaf))
            }
        }
    }
}

@Composable private fun Options(s: Snapshot, store: Store) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val limit = s.limit
    Title("Your pace")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Daily limit", Modifier.weight(1f))
        Step("−", "Lower limit", limit > 10) { store.limit = limit - 10 }
        Title("$limit", 26.sp, modifier = Modifier.width(72.dp).wrapContentWidth())
        Step("+", "Raise limit", limit < 500) { store.limit = limit + 10 }
    }
    Toggle("Floating counter", "Shows over reels. Drag it anywhere.", s.bubble) { store.bubble = it }
    Toggle("Nudge me at my limit", "Then again every 10 reels.", s.nudge) { store.nudge = it }
}

@Composable private fun Step(sign: String, label: String, on: Boolean, act: () -> Unit) =
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Leaf else Plum).clickable(on, role = Role.Button, onClick = act)
        .semantics { contentDescription = label }, Alignment.Center) { Title(sign, 24.sp, if (on) Ink else Lilac) }

@Composable private fun Toggle(name: String, hint: String, on: Boolean, set: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name); Text(hint, color = Lilac, fontSize = 14.sp, lineHeight = 19.sp) }
        Switch(on, set, Modifier.semantics { contentDescription = name }, colors = SwitchDefaults.colors(checkedTrackColor = Leaf, checkedThumbColor = Ink, uncheckedTrackColor = Plum, uncheckedThumbColor = Lilac))
    }
