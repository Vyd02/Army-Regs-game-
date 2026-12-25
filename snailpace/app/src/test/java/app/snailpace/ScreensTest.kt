package app.snailpace

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import android.view.View.MeasureSpec
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment.getApplication
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Renders the real screens to build/screens so they can be looked at without a phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h2300dp-xhdpi")
class ScreensTest {
    private val store = Store(getApplication())

    private fun seed(today: Int) {
        val e = store.prefs.edit()
        for (i in 1..80) if (i !in 33..35) {   // slowly improving, with a gap where counting was off
            val d = LocalDate.now().minusDays(i.toLong())
            val n = 18 + i / 2 + (i * 37) % 23
            e.putInt("c|$d|com.instagram.android", n).putInt("s|$d", n * 21)
        }
        e.apply()
        store.add("com.google.android.youtube", today / 4)
        store.add("com.instagram.android", today - today / 4)
        store.addSeconds(today * 21)
    }
    private fun save(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(b.width > 0)
    }
    @get:Rule val ui = createEmptyComposeRule()

    /** Changing a setting must not throw the reader back to the top, and must show at once. */
    @Test @Config(qualifiers = "w412dp-h800dp-xhdpi") fun changingLimitKeepsYourPlace() {
        seed(22)
        Robolectric.buildActivity(MainActivity::class.java).setup()
        ui.onNodeWithContentDescription("Raise limit").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Raise limit").assertIsDisplayed()
        ui.onNodeWithText("50").assertIsDisplayed()
        ui.onNodeWithContentDescription("Floating counter").performScrollTo().assertIsOn().performClick().assertIsOff()
    }
    @Test fun rangesAndOlderDays() {
        seed(22)
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ui.onNodeWithText("78 days recorded since", substring = true).assertExists()
        ui.onNodeWithText("30 days").performClick(); ui.waitForIdle(); save(a.window.decorView, "month")
        ui.onNodeWithText("12 weeks").performClick(); ui.waitForIdle(); save(a.window.decorView, "quarter")
        val old = LocalDate.now().minusDays(20).format(java.time.format.DateTimeFormatter.ofPattern("MMM d"))
        ui.onAllNodesWithText(old, substring = true).assertCountEquals(0)
        ui.onNodeWithText("Show older days").performScrollTo().performClick()
        ui.onNodeWithText(old, substring = true).assertExists()
    }
    @Test fun aDayWithCountingOnAndNoReelsIsAZero() {
        assertTrue(store.history().isEmpty())
        store.markDay()
        assertEquals(mapOf(LocalDate.now() to Day(0, 0)), store.history())
        store.add("com.instagram.android", 3); store.add("com.google.android.youtube", 2); store.addSeconds(9)
        assertEquals(Day(5, 9), store.history()[LocalDate.now()])
    }

    private fun home(name: String, on: Boolean) {
        if (on) Settings.Secure.putString(getApplication().contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, ComponentName(getApplication(), SnailService::class.java).flattenToString())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        save(a.window.decorView, name)
    }

    @Test fun firstRun() = home("first-run", false)
    @Test fun midday() { seed(22); home("tired", true) }
    @Test fun overLimit() { seed(57); home("over", true) }
    @Test @Config(qualifiers = "w320dp-h1500dp-xhdpi") fun smallPhone() { seed(133); home("small", true) }

    @Test fun overlayShowsCountAndNudge() {
        val o = Overlay(Robolectric.buildService(SnailService::class.java).get(), store)
        o.showBubble(23)
        assertEquals("23 reels today", o.bubble!!.contentDescription)
        fun lay(v: View, w: Int, mode: Int) { v.measure(MeasureSpec.makeMeasureSpec(w, mode), 0); v.layout(0, 0, v.measuredWidth, v.measuredHeight) }
        lay(o.bubble!!, 800, MeasureSpec.AT_MOST); save(o.bubble!!, "bubble")
        o.showNudge(40) {}
        assertNotNull(o.card)
        lay(o.card!!, 760, MeasureSpec.EXACTLY); save(o.card!!, "nudge")
        o.hide()
        assertNull(o.bubble); assertNull(o.card)
    }
    @Test fun bubbleCanBeTurnedOff() {
        store.bubble = false
        val o = Overlay(Robolectric.buildService(SnailService::class.java).get(), store)
        o.showBubble(3)
        assertNull(o.bubble)
    }
}
