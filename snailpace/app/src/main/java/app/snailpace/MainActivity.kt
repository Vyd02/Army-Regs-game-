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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import kotlin.math.roundToInt

private val Ink = Color(0xFF231432)
private val Leaf = Color(0xFFAEE05C)
private val Moss = Color(0xFF6FA82E)
private val Coral = Color(0xFFE83E68)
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
                key(changes) { Home(store, counting) }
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

private fun serviceOn(c: Context): Boolean {
    val me = ComponentName(c, SnailService::class.java)
    return Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        .split(':').any { ComponentName.unflattenFromString(it) == me }
}

@Composable private fun Title(s: String, size: TextUnit = 24.sp, color: Color = Color.White, modifier: Modifier = Modifier) =
    Text(s, modifier, color = color, fontFamily = Titan, fontSize = size, lineHeight = size * 1.1f)

@Composable private fun Home(store: Store, counting: Boolean) {
    val total = store.total()
    val limit = store.limit
    Column(Modifier.fillMaxSize().background(Ink).verticalScroll(rememberScrollState(), true)) {
        Hero(total, limit)
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp).padding(horizontal = 20.dp)
            .padding(top = 28.dp).navigationBarsPadding().padding(bottom = 28.dp), Arrangement.spacedBy(36.dp)) {
            if (!counting) Setup()
            Trail(total, store.seconds())
            Week(store, limit)
            Apps(store, total)
            Options(store, limit)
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

@Composable private fun Week(store: Store, limit: Int) {
    val today = LocalDate.now()
    val days = (6L downTo 0L).map(today::minusDays)
    val counts = days.map(store::total)
    val top = maxOf(counts.max(), limit) * 1.1f
    Column {
        Title("This week")
        Text("Average ${counts.average().roundToInt()} a day. The line is your limit.", Modifier.padding(top = 4.dp, bottom = 16.dp), color = Lilac)
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(top = BAR - (BAR - 20.dp) * (limit / top)).height(2.dp).background(Butter))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                days.forEachIndexed { i, d ->
                    val name = d.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault())
                    Column(Modifier.weight(1f).semantics(true) { contentDescription = "$name ${counts[i]} reels" }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.height(BAR), Alignment.BottomCenter) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${counts[i]}", Modifier.background(Ink).padding(horizontal = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                                Box(Modifier.fillMaxWidth().height(((BAR - 20.dp) * (counts[i] / top)).coerceAtLeast(4.dp))
                                    .background(if (counts[i] >= limit) Coral else Leaf, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp)))
                            }
                        }
                        Text(if (d == today) "Today" else name, Modifier.padding(top = 6.dp), fontSize = 13.sp, lineHeight = 18.sp,
                            color = if (d == today) Color.White else Lilac, softWrap = false, overflow = TextOverflow.Visible)
                    }
                }
            }
        }
    }
}
private val BAR = 150.dp

@Composable private fun Apps(store: Store, total: Int) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Title("Where they went")
    Tracked.entries.map { it to store.count(it.pkg) }.sortedByDescending { it.second }.forEach { (app, n) ->
        Column {
            Row { Text(app.label, Modifier.weight(1f)); Text("$n", fontWeight = FontWeight.Bold) }
            Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Plum)) {
                if (n > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(n / total.toFloat()).background(Leaf))
            }
        }
    }
}

@Composable private fun Options(store: Store, limit: Int) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Title("Your pace")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Daily limit", Modifier.weight(1f))
        Step("−", "Lower limit", limit > 10) { store.limit = limit - 10 }
        Title("$limit", 26.sp, modifier = Modifier.width(72.dp).wrapContentWidth())
        Step("+", "Raise limit", limit < 500) { store.limit = limit + 10 }
    }
    Toggle("Floating counter", "Shows over reels. Drag it anywhere.", store.bubble) { store.bubble = it }
    Toggle("Nudge me at my limit", "Then again every 10 reels.", store.nudge) { store.nudge = it }
}

@Composable private fun Step(sign: String, label: String, on: Boolean, act: () -> Unit) =
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Leaf else Plum).clickable(on, role = Role.Button, onClick = act)
        .semantics { contentDescription = label }, Alignment.Center) { Title(sign, 24.sp, if (on) Ink else Lilac) }

@Composable private fun Toggle(name: String, hint: String, on: Boolean, set: (Boolean) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(name); Text(hint, color = Lilac, fontSize = 14.sp, lineHeight = 19.sp) }
        Switch(on, set, Modifier.semantics { contentDescription = name }, colors = SwitchDefaults.colors(checkedTrackColor = Leaf, checkedThumbColor = Ink, uncheckedTrackColor = Plum, uncheckedThumbColor = Lilac))
    }
